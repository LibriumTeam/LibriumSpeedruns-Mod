package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.LibriumConfig;
import com.libriumteam.speedruns_mod.LibriumConfigStore;
import com.libriumteam.speedruns_mod.LibriumAuthManager;
import com.libriumteam.speedruns_mod.LibriumApiClient;
import com.libriumteam.speedruns_mod.JdkHttpTransport;
import com.libriumteam.speedruns_mod.IdempotentEventLedger;
import com.libriumteam.speedruns_mod.RunData;
import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.TargetItemTracker;
import com.libriumteam.speedruns_mod.LibriumPlatform;
import com.google.gson.*;
import java.net.URI;
import java.nio.file.*;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongConsumer;

/** All network and credential operations are serialized away from the render thread. */
public final class LibriumService {
    @FunctionalInterface public interface UriBrowser { void open(URI uri) throws Exception; }
    public static final LibriumService INSTANCE = new LibriumService();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r,"librium-api"); t.setDaemon(true); return t; });
    private final LibriumApiClient apiClient;
    private final Path file = LibriumPlatform.require().configDir().resolve("librium-speedruns.json");
    private final LibriumConfigStore configStore = new LibriumConfigStore(file);
    // Single owner of run Assignment/status/pending/paused plus RunTimer, TargetItemTracker and event/reset IDs.
    // The platform target-id mapping is resolved inside RunStateOwner under the same lock as the assignment.
    private final RunStateOwner runs = new RunStateOwner((targetId, version) ->
            LibriumPlatform.require().clientItemId(targetId, version));
    // Injected by the composition root; automated client runs replace only this OS side effect.
    private volatile UriBrowser verificationBrowser = uri -> LibriumPlatform.require().openUri(uri);
    private volatile boolean finishQueued;
    private volatile RunStateOwner.Operation queuedFinishOperation;
    private volatile LongConsumer queuedFinishCallback;
    private String tokenApi="";
    // Single owner of authorization state: challenge, generation/ticket, poll deadlines/backoff, access/refresh expiry.
    private final LibriumAuthManager auth = new LibriumAuthManager();
    // Serializes token rotations so a refresh never races itself across worker and realtime threads.
    private final Object refreshLock = new Object();
    // Serializes session token snapshots/persistence with invalidation so a stale save cannot resurrect a cleared session.
    private final Object sessionLock = new Object();
    public volatile String site=LibriumConfig.DEFAULT_SITE, api=LibriumConfig.DEFAULT_API, nickname="", message="", resetNotice="";
    // UI-only connection/operation flags remain in the client service; run state lives in RunStateOwner.
    public volatile boolean busy, connecting, startFailed;
    private LibriumService() {
        apiClient = new LibriumApiClient(() -> api, auth::accessToken, new JdkHttpTransport(), Duration.ofSeconds(15));
        load(); if (hasStoredSession()) restoreAccount();
    }
    private void load() {
        LibriumConfigStore.LoadResult loaded = configStore.load();
        LibriumConfig config = loaded.config();
        site = config.site(); api = config.api(); tokenApi = config.tokenApi();
        String refresh = config.refreshToken();
        if (!refresh.isEmpty()) auth.restoreRefreshOnly(refresh);
        message = loaded.notice();
        if (loaded.shouldSave()) {
            try { save(); } catch (Exception e) { message = "Ошибка сохранения настроек"; }
        }
    }
    private void save() throws Exception {
        configStore.save(new LibriumConfig(site, api, auth.refreshToken(), tokenApi));
    }
    private static String str(JsonObject o,String key,String fallback) { return o.has(key)&&!o.get(key).isJsonNull()?o.get(key).getAsString():fallback; }
    private JsonObject post(String path,JsonObject body,boolean auth) throws Exception { return request("POST",path,body,auth); }
    private JsonObject request(String method,String path,JsonObject body,boolean authenticated) throws Exception {
        if(authenticated) {
            long generation;
            synchronized (sessionLock) { generation = auth.generation(); }
            if (!auth.accessTokenUsable()) refresh();
            try { return requestLocked(method,path,body,true); }
            catch (RemoteApiException error) {
                if (!auth.isCurrent(generation)) throw new StaleAuthorizationException();
                if (error.status != 401) throw error;
                refresh(true);
                return requestLocked(method,path,body,true);
            }
        }
        return requestLocked(method,path,body,false);
    }
    private JsonObject requestLocked(String method,String path,JsonObject body,boolean auth) throws Exception {
        try {
            return apiClient.request(method,path,body,auth);
        } catch (LibriumApiClient.NoActiveRunException noActive) {
            throw new NoActiveRunException();
        } catch (LibriumApiClient.ApiException error) {
            if (error.code().equals("ALREADY_STARTED")) throw new IllegalStateException("Забег уже начат. Проверьте его на сайте.");
            throw new RemoteApiException(error.code(),error.status());
        }
    }
    private LibriumAuthManager.Tokens parseTokens(JsonObject o) throws Exception {
        String newAccess = str(o,"accessToken",""), newRefresh = str(o,"refreshToken","");
        if (newAccess.isEmpty() || newRefresh.isEmpty()) throw new IllegalStateException("Сервер не вернул данные для входа");
        long expiresIn = o.has("expiresIn") ? o.get("expiresIn").getAsLong() : 900;
        long refreshExpiresIn = o.has("refreshExpiresIn") ? o.get("refreshExpiresIn").getAsLong() : 0;
        if (refreshExpiresIn <= 0) refreshExpiresIn = 7_776_000;
        return new LibriumAuthManager.Tokens(newAccess, newRefresh, expiresIn, refreshExpiresIn);
    }
    /** Persists the current session pair snapshot; the refresh token stays bound to the API that issued it. */
    private void persistSessionLocked() throws Exception {
        if (auth.hasRefresh()) tokenApi = api; else tokenApi = "";
        save();
    }
    private void refresh() throws Exception { refresh(false); }
    private void refresh(boolean force) throws Exception {
        synchronized (refreshLock) {
            if (!force && !auth.needsAccessRefresh()) return;
            long generation; String rt;
            synchronized (sessionLock) {
                generation = auth.generation();
                rt = auth.refreshToken();
                if (rt.isEmpty() && !auth.isCurrent(generation)) throw new StaleAuthorizationException();
            }
            if (rt.isEmpty()) throw new RemoteApiException("REAUTH_REQUIRED",401);
            JsonObject b=new JsonObject();b.addProperty("refreshToken",rt);
            JsonObject o;
            try { o = post("/mod/auth/refresh",b,false); }
            catch (RemoteApiException error) {
                if (!auth.isCurrent(generation)) throw new StaleAuthorizationException();
                throw error;
            }
            LibriumAuthManager.Tokens rotated;
            try { rotated = parseTokens(o); }
            catch (Exception invalid) {
                if (!auth.isCurrent(generation)) throw new StaleAuthorizationException();
                throw invalid;
            }
            synchronized (sessionLock) {
                if (!auth.rotateTokens(generation, rotated)) throw new StaleAuthorizationException();
                persistSessionLocked();
            }
        }
    }
    private void readAccount() throws Exception {
        long generation;
        synchronized (sessionLock) { generation = auth.generation(); }
        JsonObject o = request("GET","/mod/auth/me",null,true);
        synchronized (sessionLock) {
            if (!auth.isCurrent(generation)) return; // cancelled/logged out while the query was in flight
            String name = str(o,"nickname","");
            if (name.isBlank()) throw new IllegalStateException("Сервер не вернул имя аккаунта. Повторите проверку.");
            nickname = name;
            message = "Аккаунт привязан";
        }
    }
    public void restoreAccount() {
        if (busy || !hasStoredSession()) return;
        message = "Проверяем аккаунт…";
        submit(this::readAccount);
    }
    static final class RemoteApiException extends Exception {
        final String code;
        final int status;
        RemoteApiException(String code,int status){super("Сервер ответил: HTTP "+status);this.code=code;this.status=status;}
        boolean sessionExpired(){return status == 401 || code.equals("REAUTH_REQUIRED") || code.equals("EXPIRED") || code.equals("REVOKED");}
    }
    /** Result belongs to an older authorization generation; it must not change the current session or UI. */
    static final class StaleAuthorizationException extends Exception {
        StaleAuthorizationException(){super("stale authorization");}
    }
    /** Result belongs to an older run/transition context and is intentionally ignored. */
    static final class StaleRunResultException extends Exception {
        StaleRunResultException(){super("stale run result");}
    }
    static final class NoActiveRunException extends Exception {
        NoActiveRunException(){super("Нет задания. Зайдите на сайт и получите его.");}
    }
    private void submit(Checked task) {
        if (busy) return;
        busy=true;
        worker.submit(()->{
            try { task.run(); }
            catch(Exception e) {
                if (e instanceof StaleAuthorizationException || e instanceof StaleRunResultException || e instanceof FinishRetryQueuedException) { /* handled or stale result */ }
                else {
                    if (e instanceof RemoteApiException error && error.sessionExpired() && hasStoredSession()) {
                        LibriumPlatform.require().onLoggedOut();
                        clearLocalSession("Привязка больше не действует. Привяжите аккаунт заново.");
                    } else {
                        message=e instanceof NoActiveRunException ? e.getMessage() : e instanceof java.net.ConnectException ? "Нет связи с сервером Librium" : e instanceof java.net.SocketTimeoutException ? "Сервер Librium не ответил вовремя. Повторите запрос." : e instanceof java.io.IOException ? "Соединение с сервером Librium прервано. Проверьте адрес API и доступность сервера." : "Ошибка: "+e.getMessage();
                    }
                }
            } finally {
                busy=false;
                RunStateOwner.Snapshot snapshot = runs.snapshot();
                if (finishQueued && queuedFinishOperation != null && snapshot.hasRun() && snapshot.finishPending()) {
                    RunStateOwner.Operation operation = queuedFinishOperation;
                    LongConsumer callback = queuedFinishCallback;
                    queuedFinishOperation=null; queuedFinishCallback=null; finishQueued=false;
                    if (operationContextCurrent(operation)) sendEventOperation(operation, callback);
                } else if (!snapshot.finishPending() || !snapshot.hasRun()) {
                    finishQueued=false; queuedFinishOperation=null; queuedFinishCallback=null;
                }
            }
        });
    }
    @FunctionalInterface private interface Checked { void run() throws Exception; }
    public void login() {
        if (busy) return;
        final long generation;
        synchronized (sessionLock) {
            auth.cancelDeviceAuthorization(); // replace an already active code on explicit re-request
            generation = auth.beginDeviceAuthorization();
        }
        if (generation < 0) return;
        message="Получаем код привязки...";
        submit(()->{
            JsonObject o;
            try {
                o = post("/mod/auth/device", null, false);
            } catch (RemoteApiException e) {
                auth.failDeviceCodeRequest(generation, e.code);
                if (e.status == 404)
                    throw new IllegalStateException("API привязки недоступен. Проверьте адрес API в настройках мода.");
                if (e.status == 429)
                    throw new IllegalStateException("Слишком много запросов кода. Попробуйте позже.");
                throw e;
            } catch (Exception transport) {
                auth.failDeviceCodeRequest(generation, "");
                throw transport;
            }
            LibriumAuthManager.DeviceCode device;
            try {
                String deviceCode=str(o,"deviceCode",""), userCode=str(o,"userCode","");
                if(deviceCode.isEmpty()||userCode.isEmpty())throw new IllegalStateException("Сервер не вернул код привязки");
                long expiresIn = o.has("expiresIn") ? o.get("expiresIn").getAsLong() : 600;
                long interval = o.has("interval") ? o.get("interval").getAsLong() : 5;
                // The real client floors the poll interval at 8 seconds regardless of the server value.
                long intervalSeconds = Math.max(8, interval);
                device = new LibriumAuthManager.DeviceCode(deviceCode, userCode, str(o,"verificationPath",""), expiresIn, intervalSeconds);
            } catch (RuntimeException parseError) {
                auth.failDeviceCodeRequest(generation, "INVALID_CODE_RESPONSE");
                throw parseError;
            }
            if(!auth.receiveDeviceCode(generation, device))return; // cancelled/replaced: no UI, no browser
            message="Введите код на сайте и подтвердите привязку";
            scheduleVerificationPage(generation);
        });
    }
    private void scheduleVerificationPage(long generation) {
        LibriumPlatform.require().executeOnClientThread(() -> {
            synchronized (sessionLock) {
                if (!auth.isCurrent(generation) || auth.challenge() == null) return;
            }
            openVerificationPage();
        });
    }
    public String code() {
        LibriumAuthManager.Challenge challenge = auth.challenge();
        return challenge == null ? "" : challenge.userCode();
    }
    public void openVerificationPage() {
        LibriumAuthManager.Challenge challenge = auth.challenge();
        String path = (challenge != null && !challenge.verificationPath().isBlank()) ? challenge.verificationPath() : "/speedruns/connect";
        String userCode = code();
        String target = site + path + (userCode.matches("[A-F0-9]{8}") ? "?code=" + userCode : "");
        try { verificationBrowser.open(URI.create(target)); }
        catch(Exception e) { message="Откройте "+target+" вручную"; }
    }
    /** Opens a Librium page through the same injected browser seam as the device-code flow. */
    public void openSite(String target) {
        if (target == null || target.isBlank()) return;
        try { verificationBrowser.open(URI.create(target)); }
        catch(Exception e) { message="Не удалось открыть браузер"; }
    }
    public void pollNow() {
        if (busy) return;
        LibriumAuthManager.State before = auth.state();
        LibriumAuthManager.PollTicket ticket = auth.beginPoll(true);
        if (ticket == null) { handlePollNull(before); return; }
        doPoll(ticket);
    }
    public void cancelLogin() {
        synchronized (sessionLock) { auth.cancelDeviceAuthorization(); }
        message="Привязка отменена";
    }
    public void poll() {
        if (busy) return;
        LibriumAuthManager.State before = auth.state();
        LibriumAuthManager.PollTicket ticket = auth.beginPoll(false);
        if (ticket == null) { handlePollNull(before); return; }
        doPoll(ticket);
    }
    private void handlePollNull(LibriumAuthManager.State before) {
        // Announce local expiry once on the transition; never overwrite an already-EXPIRED UI line every tick.
        if (before != LibriumAuthManager.State.EXPIRED && auth.state() == LibriumAuthManager.State.EXPIRED) {
            message="Код истёк. Запросите новый.";
        }
    }
    private void doPoll(LibriumAuthManager.PollTicket ticket) {
        final String currentDevice = ticket.deviceCode();
        message="Проверяем подтверждение на сайте…";
        submit(()->{
            JsonObject b=new JsonObject();b.addProperty("deviceCode",currentDevice);
            JsonObject o;
            try { o=post("/mod/auth/token",b,false); }
            catch (RemoteApiException error) {
                LibriumAuthManager.PollResult mapped = mapPollError(error);
                if (mapped == null) { auth.releasePoll(ticket); throw error; }
                if (!auth.completePoll(ticket, mapped)) { auth.releasePoll(ticket); return; } // stale: no UI change
                applyPollMessage(mapped);
                return;
            }
            catch (Exception transport) { auth.releasePoll(ticket); throw transport; }
            String status=str(o,"status","");
            if (status.equals("approved")) {
                LibriumAuthManager.Tokens tokens;
                try { tokens = parseTokens(o); }
                catch (Exception invalid) { auth.releasePoll(ticket); throw invalid; }
                if(!auth.completePoll(ticket, LibriumAuthManager.PollResult.approved(tokens))) { auth.releasePoll(ticket); return; }
                synchronized (sessionLock) {
                    if (!auth.isCurrent(ticket.generation())) return;
                    persistSessionLocked();
                }
                if (!auth.isCurrent(ticket.generation())) return;
                LibriumPlatform.require().onAuthenticated(); readAccount();
                return;
            }
            LibriumAuthManager.PollResult result = switch (status) {
                case "denied" -> LibriumAuthManager.PollResult.denied();
                case "pending" -> LibriumAuthManager.PollResult.pending();
                default -> LibriumAuthManager.PollResult.failed("UNKNOWN_STATUS");
            };
            if(!auth.completePoll(ticket, result)) { auth.releasePoll(ticket); return; } // cancelled/replaced generation: no UI
            applyPollMessage(result);
        });
    }
    private LibriumAuthManager.PollResult mapPollError(RemoteApiException error) {
        if (error.status == 410 || error.code.equals("CONSUMED")) return LibriumAuthManager.PollResult.expired();
        if (error.status == 429) return LibriumAuthManager.PollResult.rateLimited(30_000);
        if (error.code.equals("DEVICE_LIMIT_REACHED")) return LibriumAuthManager.PollResult.deviceLimit();
        return null;
    }
    private void applyPollMessage(LibriumAuthManager.PollResult result) {
        switch (result.status()) {
            case PENDING -> message="Ожидаем подтверждения на сайте";
            case DENIED -> message="Привязка отклонена на сайте";
            case EXPIRED -> message="Код истёк или уже использован. Запросите новый.";
            case DEVICE_LIMIT_REACHED -> message="Слишком много привязанных устройств. Отвяжите лишнее и запросите новый код.";
            case RATE_LIMITED -> message="Запросов слишком много. Повторим проверку через 30 секунд.";
            case FAILED -> message="Сервер вернул неизвестный статус привязки";
            case APPROVED -> { /* handled by doPoll */ }
        }
    }
    public void logout(){submit(()->{post("/mod/auth/logout",null,true);LibriumPlatform.require().onLoggedOut();synchronized(sessionLock){auth.logout();nickname="";runs.clearAll();finishQueued=false;queuedFinishOperation=null;queuedFinishCallback=null;persistSessionLocked();message="Вы вышли";}});}
    public record RealtimeCredentials(String url,String accessToken,long expiresAt){}
    public record RealtimeFetch(RunStateOwner.Context context, boolean empty, RunData run){}
    public RunStateOwner.Snapshot runSnapshot(){ return runs.snapshot(); }
    public String runId(){ return runs.snapshot().runId(); }
    public String address(){ return runs.snapshot().address(); }
    public String targetId(){ return runs.snapshot().targetId(); }
    public String targetName(){ return runs.snapshot().targetName(); }
    public String projectName(){ return runs.snapshot().projectName(); }
    public String version(){ return runs.snapshot().version(); }
    public String runStatus(){ return runs.snapshot().status(); }
    public long revision(){ return runs.snapshot().revision(); }
    public boolean running(){ return runs.snapshot().locallyActive(); }
    public boolean startPending(){ return runs.snapshot().startPending(); }
    public boolean resetPending(){ return runs.snapshot().resetPending(); }
    public boolean finishPending(){ return runs.snapshot().finishPending(); }
    private RunStateOwner.Context captureContext() {
        synchronized (sessionLock) { return runs.context(auth.generation()); }
    }
    private boolean contextCurrent(RunStateOwner.Context context) {
        synchronized (sessionLock) {
            return context != null && auth.isCurrent(context.sessionGeneration()) && runs.isCurrent(context);
        }
    }
    private boolean operationContextCurrent(RunStateOwner.Operation operation) {
        return operation != null && contextCurrent(operation.context());
    }
    private boolean resetOperationCurrent(RunStateOwner.ResetOperation operation) {
        synchronized (sessionLock) {
            return operation != null && auth.isCurrent(operation.context().sessionGeneration()) && runs.isCurrentReset(operation);
        }
    }
    private RunStateOwner.ApplyResult applyFetchResult(RunStateOwner.Context context, RunData data) {
        synchronized (sessionLock) {
            if (!auth.isCurrent(context.sessionGeneration())) return RunStateOwner.ApplyResult.STALE_SESSION;
            return runs.applyFetchSnapshot(context, auth.generation(), data);
        }
    }
    private RunStateOwner.ApplyResult applyEmptyResult(RunStateOwner.Context context) {
        synchronized (sessionLock) {
            if (!auth.isCurrent(context.sessionGeneration())) return RunStateOwner.ApplyResult.STALE_SESSION;
            RunStateOwner.ApplyResult result = runs.applyEmptySnapshot(context, auth.generation());
            if (result == RunStateOwner.ApplyResult.CLEARED) { finishQueued=false; queuedFinishOperation=null; queuedFinishCallback=null; }
            return result;
        }
    }
    private RunStateOwner.EventSettlement applyEventSettlement(RunStateOwner.Operation operation, RunData data) {
        synchronized (sessionLock) {
            if (!auth.isCurrent(operation.context().sessionGeneration())) {
                RunStateOwner.Snapshot snapshot = runs.snapshot();
                return new RunStateOwner.EventSettlement(RunStateOwner.ApplyResult.STALE_SESSION, snapshot, snapshot, false, false, "");
            }
            return runs.applyEventResponseAndSettle(operation, auth.generation(), data);
        }
    }
    private RunStateOwner.ApplyResult applyResetResult(RunStateOwner.ResetOperation operation, RunData data) {
        synchronized (sessionLock) {
            if (!auth.isCurrent(operation.context().sessionGeneration())) return RunStateOwner.ApplyResult.STALE_SESSION;
            return runs.applyResetResponse(operation, auth.generation(), data);
        }
    }
    private boolean failResetOperation(RunStateOwner.ResetOperation operation) {
        synchronized (sessionLock) {
            if (!auth.isCurrent(operation.context().sessionGeneration())) return false;
            return runs.failReset(operation, auth.generation());
        }
    }
    private boolean failEventOperation(RunStateOwner.Operation operation, boolean keepFinishPending, boolean uncertain) {
        synchronized (sessionLock) {
            if (!auth.isCurrent(operation.context().sessionGeneration())) return false;
            return runs.failEvent(operation, auth.generation(), keepFinishPending, uncertain);
        }
    }
    private static boolean isApplied(RunStateOwner.ApplyResult result) {
        return result == RunStateOwner.ApplyResult.APPLIED || result == RunStateOwner.ApplyResult.CONFIRMED_START || result == RunStateOwner.ApplyResult.UNCHANGED;
    }
    public void fetch(){
        if(busy){message="Дождитесь завершения запроса";return;}
        if(!hasStoredSession()){message="Сначала привяжите аккаунт";return;}
        message="Проверяем задание...";
        RunStateOwner.Context context = captureContext();
        submit(()->{try{
            RunData data=RunData.parse(request("GET","/mod/runs/current",null,true));
            RunStateOwner.ApplyResult result=applyFetchResult(context,data);
            if(result==RunStateOwner.ApplyResult.STALE_SESSION) throw new StaleAuthorizationException();
            if(!isApplied(result)) throw new StaleRunResultException();
            RunStateOwner.Snapshot snapshot=runs.snapshot();
            message=snapshot.status().equals("interrupted")?"Предыдущая попытка прервана. Начните её заново.":snapshot.status().equals("running")?"Забег можно продолжить": "Задание загружено";
        }catch(NoActiveRunException noRun){
            RunStateOwner.ApplyResult result=applyEmptyResult(context);
            if(result==RunStateOwner.ApplyResult.STALE_SESSION) throw new StaleAuthorizationException();
            if(result!=RunStateOwner.ApplyResult.CLEARED && result!=RunStateOwner.ApplyResult.UNCHANGED) throw new StaleRunResultException();
            message=noRun.getMessage();
        }catch(Exception e){
            if(e instanceof StaleAuthorizationException || e instanceof StaleRunResultException) throw e;
            if(!contextCurrent(context)) throw new StaleRunResultException();
            throw e;
        }});
    }
    public void startTracked(RunStateOwner.Snapshot expected, int initialInventoryCount) {
        if (busy) return;
        RunStateOwner.Operation operation;
        synchronized (sessionLock) {
            operation = runs.beginTrackedStart(auth.generation(), expected, initialInventoryCount);
        }
        if (operation == null) return;
        showStartPending();
        sendEventOperation(operation, null);
    }
    /** Inventory observations are accepted even while another network operation is in flight. */
    public TargetItemTracker.Observation observeTarget(int targetInventoryCount){
        return runs.observeTarget(targetInventoryCount);
    }
    /** Rejects a count computed from an assignment snapshot that is no longer current. */
    public TargetItemTracker.Observation observeTarget(RunStateOwner.Snapshot expected, int targetInventoryCount){
        if (expected == null) return TargetItemTracker.Observation.NONE;
        return runs.observeTarget(expected.runId(), expected.targetId(), expected.version(), targetInventoryCount);
    }
    public long elapsedNowMilliseconds(){return runs.elapsedMillis();}
    public boolean hasStoredSession(){return auth.hasStoredSession();}
    public RealtimeCredentials realtimeCredentials() throws Exception { return realtimeCredentials(false); }
    public RealtimeCredentials realtimeCredentials(boolean forceRefresh) throws Exception {
        if(forceRefresh || auth.needsAccessRefresh()) refresh(forceRefresh);
        String access=auth.accessToken();
        if(access.isEmpty())throw new RemoteApiException("REAUTH_REQUIRED",401);
        URI base=URI.create(api);
        String scheme="https".equalsIgnoreCase(base.getScheme())?"wss":"ws";
        String path=base.getRawPath();if(path==null)path="";while(path.endsWith("/"))path=path.substring(0,path.length()-1);
        return new RealtimeCredentials(scheme+"://"+base.getRawAuthority()+path+"/realtime",access,auth.accessExpiresAtMillis());
    }
    public RealtimeFetch fetchRealtimeRun() throws Exception {
        RunStateOwner.Context context=captureContext();
        try{return new RealtimeFetch(context,false,RunData.parse(request("GET","/mod/runs/current",null,true)));}
        catch(NoActiveRunException noRun){return new RealtimeFetch(context,true,null);}
    }
    public RunStateOwner.ApplyResult applyRealtimeFetch(RealtimeFetch fetch){
        synchronized(sessionLock){
            if(!auth.isCurrent(fetch.context().sessionGeneration())) return RunStateOwner.ApplyResult.STALE_SESSION;
            RunStateOwner.ApplyResult result=fetch.empty()?runs.applyEmptySnapshot(fetch.context(),auth.generation()):runs.applyRealtimeSnapshot(fetch.context(),auth.generation(),fetch.run());
            if(result==RunStateOwner.ApplyResult.CLEARED){finishQueued=false;queuedFinishOperation=null;queuedFinishCallback=null;}
            return result;
        }
    }
    public void clearLocalSession(String notice){
        synchronized(sessionLock){
            auth.logout();nickname="";runs.clearAll();finishQueued=false;queuedFinishOperation=null;queuedFinishCallback=null;tokenApi="";
            try{persistSessionLocked();}catch(Exception ignored){}
            message=notice;
        }
    }
    public void event(String type){ event(type, null); }

    public void finish(java.util.function.LongConsumer onFinished){
        event("finish", onFinished);
    }

    private void event(String type, java.util.function.LongConsumer onFinished){
        IdempotentEventLedger.EventType ledgerType=switch(type){
            case "start" -> IdempotentEventLedger.EventType.START;
            case "finish" -> IdempotentEventLedger.EventType.FINISH;
            case "disconnect" -> IdempotentEventLedger.EventType.DISCONNECT;
            default -> IdempotentEventLedger.EventType.HEARTBEAT;
        };
        if (ledgerType == IdempotentEventLedger.EventType.START || ledgerType == IdempotentEventLedger.EventType.DISCONNECT || ledgerType == IdempotentEventLedger.EventType.HEARTBEAT) {
            if (busy) return;
            RunStateOwner.Operation operation;
            synchronized (sessionLock) { operation = runs.beginEvent(auth.generation(), ledgerType); }
            if (operation == null) return;
            if (ledgerType == IdempotentEventLedger.EventType.START) {
                showStartPending();
            }
            sendEventOperation(operation, onFinished);
            return;
        }
        // A confirmed target may arrive while another request owns the worker; freeze/queue the finish.
        RunStateOwner.Operation operation;
        synchronized (sessionLock) { operation = runs.beginEvent(auth.generation(), ledgerType); }
        if (operation == null) return;
        if (busy) {
            finishQueued=true; queuedFinishOperation=operation; queuedFinishCallback=onFinished;
            message="Связь занята. Подтверждаем завершение...";
            return;
        }
        sendEventOperation(operation, onFinished);
    }

    private void showStartPending() {
        startFailed = false;
        resetNotice = "";
        message = "Подтверждаем запуск забега...";
    }

    private void sendEventOperation(RunStateOwner.Operation operation, LongConsumer onFinished) {
        submit(()->{
            try {
                String type=switch(operation.type()) {
                    case START -> "start";
                    case FINISH -> "finish";
                    case DISCONNECT -> "disconnect";
                    case HEARTBEAT -> "heartbeat";
                };
                JsonObject b=new JsonObject();b.addProperty("eventId",operation.eventId());b.addProperty("type",type);
                if(operation.type()==IdempotentEventLedger.EventType.FINISH)b.addProperty("targetId",operation.targetId());
                JsonObject result=null;java.io.IOException lastIo=null;
                for(int attempt=0;attempt<2;attempt++){
                    if(!operationContextCurrent(operation)) throw new StaleRunResultException();
                    runs.beginEventAttempt(operation);
                    try{result=post("/mod/runs/"+operation.runId()+"/events",b,true);lastIo=null;break;}
                    catch(java.io.IOException io){lastIo=io;if(operation.type()!=IdempotentEventLedger.EventType.START&&operation.type()!=IdempotentEventLedger.EventType.FINISH)throw io;if(attempt==0)Thread.sleep(500);}
                }
                if(result==null)throw lastIo;
                runs.resolveEvent(operation);
                RunData.EventProjection response=RunData.parseEvent(result);
                RunStateOwner.EventSettlement settlement=applyEventSettlement(operation,response.run());
                if(settlement.result()==RunStateOwner.ApplyResult.STALE_SESSION) throw new StaleAuthorizationException();
                if(!settlement.accepted()) throw new StaleRunResultException();
                handleEventSettled(operation, result, response, settlement, onFinished);
            }catch(Exception e){
                if(e instanceof StaleAuthorizationException || e instanceof StaleRunResultException) throw e;
                boolean definitive=e instanceof RemoteApiException;
                boolean uncertain=e instanceof java.io.IOException;
                if(definitive)runs.resolveEvent(operation);
                if(operation.type()==IdempotentEventLedger.EventType.START){
                    boolean current=failEventOperation(operation,false,uncertain);
                    if(!current) throw new StaleRunResultException();
                    startFailed=true;
                    throw e;
                }
                if(operation.type()==IdempotentEventLedger.EventType.FINISH){
                    int attempts=runs.eventAttempts(operation);
                    if(uncertain&&attempts<4){
                        boolean current=failEventOperation(operation,true,true);
                        if(!current) throw new StaleRunResultException();
                        finishQueued=true;queuedFinishOperation=operation;queuedFinishCallback=onFinished;
                        message="Связь потеряна. Повторяем подтверждение финиша…";
                        throw new FinishRetryQueuedException();
                    }
                    boolean current=failEventOperation(operation,false,uncertain);
                    if(!current) throw new StaleRunResultException();
                    if(definitive&&e instanceof RemoteApiException remote&&(remote.code.equals("INVALID_RUN_TRANSITION")||remote.code.equals("RUN_NOT_FOUND")||remote.code.equals("RUN_PAUSED")))resetNotice="Забег изменён или на паузе. Проверьте задание в меню.";
                    throw e;
                }
                boolean current=failEventOperation(operation,false,uncertain);
                if(!current) throw new StaleRunResultException();
                if(definitive&&e instanceof RemoteApiException remote&&(remote.code.equals("INVALID_RUN_TRANSITION")||remote.code.equals("RUN_NOT_FOUND")||remote.code.equals("RUN_PAUSED")))resetNotice="Забег изменён или на паузе. Проверьте задание в меню.";
                throw e;
            }
        });
    }

    private static final class FinishRetryQueuedException extends Exception {
        FinishRetryQueuedException(){super("finish retry queued");}
    }

    private void handleEventSettled(RunStateOwner.Operation operation, JsonObject raw, RunData.EventProjection response,
                                    RunStateOwner.EventSettlement settlement, LongConsumer onFinished) {
        RunStateOwner.Snapshot applied=settlement.applied();
        if(operation.type()==IdempotentEventLedger.EventType.START){
            if(settlement.result()==RunStateOwner.ApplyResult.CONFIRMED_START || (applied.locallyActive()&&applied.status().equals("running"))){
                startFailed=false;message="Забег начался";
            }else{
                startFailed=true;message="Забег не запущен: "+applied.status();
            }
            return;
        }
        if(operation.type()==IdempotentEventLedger.EventType.FINISH){
            long seconds=raw.has("seconds")&&!raw.get("seconds").isJsonNull()?raw.get("seconds").getAsLong():applied.elapsedMilliseconds()/1000L;
            if(settlement.finishCompleted()&&operation.runId().equals(settlement.runId())&&operation.runId().equals(response.run().runId())){
                finishQueued=false;queuedFinishOperation=null;queuedFinishCallback=null;
                if(onFinished!=null)onFinished.accept(seconds);
            }else{
                message="Статус: "+applied.status();
            }
            return;
        }
        if(operation.type()==IdempotentEventLedger.EventType.DISCONNECT){
            if(applied.status().equals("running")&&applied.serverPaused()){
                message="Забег на паузе. Вернитесь на сервер, чтобы продолжить.";
            }
            return;
        }
        if(operation.type()==IdempotentEventLedger.EventType.HEARTBEAT){
            message="Статус: "+applied.status();
        }
    }
    public void reset(String reason){
        if(busy||runs.snapshot().runId().isEmpty())return;
        RunStateOwner.ResetOperation operation;
        synchronized(sessionLock){operation=runs.beginReset(auth.generation(),reason);}
        if(operation==null)return;
        resetNotice=reason.equals("death")?"Вы погибли. Сбрасываем попытку...":"Сбрасываем попытку...";
        submit(()->{try{
            if(!resetOperationCurrent(operation))throw new StaleRunResultException();
            JsonObject b=new JsonObject();b.addProperty("requestId",operation.requestId());b.addProperty("reason",reason);
            JsonObject result;
            try{runs.beginResetAttempt(operation);result=post("/mod/runs/"+operation.runId()+"/reset",b,true);}
            catch(java.io.IOException first){Thread.sleep(500);if(!resetOperationCurrent(operation))throw new StaleRunResultException();runs.beginResetAttempt(operation);result=post("/mod/runs/"+operation.runId()+"/reset",b,true);}
            RunData data=RunData.parse(result);
            RunStateOwner.ApplyResult applied=applyResetResult(operation,data);
            if(applied==RunStateOwner.ApplyResult.STALE_SESSION)throw new StaleAuthorizationException();
            if(applied!=RunStateOwner.ApplyResult.APPLIED){
                boolean wasCurrent=failResetOperation(operation);
                if(wasCurrent){resetNotice="Не удалось сбросить попытку. Откройте меню задания.";message=resetNotice;}
                throw new StaleRunResultException();
            }
            finishQueued=false;queuedFinishOperation=null;queuedFinishCallback=null;
            resetNotice=reason.equals("death")?"Вы погибли: попытка сброшена. Начните задание заново.":"Попытка отменена. Задание можно начать заново.";
            message=resetNotice;
        }catch(Exception e){
            if(e instanceof StaleAuthorizationException||e instanceof StaleRunResultException)throw e;
            boolean current=failResetOperation(operation);
            if(!current)throw new StaleRunResultException();
            resetNotice="Не удалось сбросить попытку. Откройте меню задания.";
            throw e;
        }});
    }

}

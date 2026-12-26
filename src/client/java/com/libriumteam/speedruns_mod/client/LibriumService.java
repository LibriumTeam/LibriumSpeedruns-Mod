package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.LibriumConfig;
import com.libriumteam.speedruns_mod.LibriumConfigStore;
import com.libriumteam.speedruns_mod.IdempotentEventLedger;
import com.libriumteam.speedruns_mod.LibriumAuthManager;
import com.libriumteam.speedruns_mod.LibriumApiClient;
import com.libriumteam.speedruns_mod.JdkHttpTransport;
import com.libriumteam.speedruns_mod.RunTimer;
import com.libriumteam.speedruns_mod.TargetItemTracker;
import com.libriumteam.speedruns_mod.RunData;
import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.LongConsumer;

/** All network and credential operations are serialized away from the render thread. */
public final class LibriumService {
    @FunctionalInterface public interface UriBrowser { void open(URI uri) throws Exception; }
    public static final LibriumService INSTANCE = new LibriumService();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r,"librium-api"); t.setDaemon(true); return t; });
    private final LibriumApiClient apiClient;
    private final Path file = FabricLoader.getInstance().getConfigDir().resolve("librium-speedruns.json");
    private final LibriumConfigStore configStore = new LibriumConfigStore(file);
    private final IdempotentEventLedger eventLedger = new IdempotentEventLedger();
    // Injected by the composition root; automated client runs replace only this OS side effect.
    private volatile UriBrowser verificationBrowser = com.mojang.blaze3d.Blaze3D::openUri;
    private final RunTimer runTimer = new RunTimer();
    private final TargetItemTracker targetTracker = new TargetItemTracker();
    private volatile boolean finishQueued;
    private volatile LongConsumer queuedFinishCallback;
    private String tokenApi="";
    private String resetRunId="", resetRequestId="", resetReason="";
    // Single owner of authorization state: challenge, generation/ticket, poll deadlines/backoff, access/refresh expiry.
    private final LibriumAuthManager auth = new LibriumAuthManager();
    // Serializes token rotations so a refresh never races itself across worker and realtime threads.
    private final Object refreshLock = new Object();
    // Serializes session token snapshots/persistence with invalidation so a stale save cannot resurrect a cleared session.
    private final Object sessionLock = new Object();
    public volatile String site=LibriumConfig.DEFAULT_SITE, api=LibriumConfig.DEFAULT_API, nickname="", message="", runId="", address="", targetId="", targetName="", version="", projectName="", runStatus="", resetNotice="";
    public volatile boolean busy, connecting, running, startPending, startFailed, resetPending;
    public volatile long elapsedMilliseconds, revision;
    public volatile long startNanos, stoppedNanos;
    public volatile int initialTargetCount;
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
    static final class NoActiveRunException extends Exception {
        NoActiveRunException(){super("Нет задания. Зайдите на сайт и получите его.");}
    }
    private void submit(Checked task) {
        if (busy) return;
        busy=true;
        worker.submit(()->{
            try { task.run(); }
            catch(Exception e) {
                if (e instanceof StaleAuthorizationException) { /* ignore stale authorization result */ }
                else {
                    if (running) stoppedNanos=0;
                    if (e instanceof RemoteApiException error && error.sessionExpired() && hasStoredSession()) {
                        LibriumRealtime.INSTANCE.onLoggedOut();
                        clearLocalSession("Привязка больше не действует. Привяжите аккаунт заново.");
                    } else {
                        message=e instanceof NoActiveRunException ? e.getMessage() : e instanceof java.net.ConnectException ? "Нет связи с сервером Librium" : e instanceof HttpTimeoutException ? "Сервер Librium не ответил вовремя. Повторите запрос." : e instanceof java.io.IOException ? "Соединение с сервером Librium прервано. Проверьте адрес API и доступность сервера." : "Ошибка: "+e.getMessage();
                    }
                }
            } finally {
                busy=false;
                if(finishQueued && running && !runId.isEmpty()){
                    finishQueued=false;LongConsumer callback=queuedFinishCallback;queuedFinishCallback=null;
                    event("finish",callback);
                }else if(!running||runId.isEmpty()){finishQueued=false;queuedFinishCallback=null;}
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
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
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
    public void pollNow() {
        if (busy) return;
        LibriumAuthManager.PollTicket ticket = auth.beginPoll(true);
        if (ticket == null) { handlePollNull(); return; }
        doPoll(ticket);
    }
    public void cancelLogin() {
        synchronized (sessionLock) { auth.cancelDeviceAuthorization(); }
        message="Привязка отменена";
    }
    public void poll() {
        if (busy) return;
        LibriumAuthManager.PollTicket ticket = auth.beginPoll(false);
        if (ticket == null) { handlePollNull(); return; }
        doPoll(ticket);
    }
    private void handlePollNull() {
        if (auth.state() == LibriumAuthManager.State.EXPIRED) {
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
                LibriumRealtime.INSTANCE.onAuthenticated(); readAccount();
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
    public void logout(){submit(()->{post("/mod/auth/logout",null,true);LibriumRealtime.INSTANCE.onLoggedOut();synchronized(sessionLock){auth.logout();nickname="";runId="";targetTracker.reset();runTimer.reset();persistSessionLocked();message="Вы вышли";}});}
    public record RunSnapshot(String runId,String address,String targetId,String targetName,String projectName,String version,String status,long elapsedMilliseconds,long revision){}
    public record RealtimeCredentials(String url,String accessToken,long expiresAt){}
    private RunSnapshot parseRun(JsonObject o){
        RunData run=RunData.parse(o);
        return new RunSnapshot(run.runId(),run.address(),run.targetId(),run.targetName(),run.projectName(),run.version(),run.status().wire(),run.elapsedMilliseconds(),run.revision());
    }
    private void applySnapshot(RunSnapshot snapshot){
        runId=snapshot.runId();address=snapshot.address();targetId=snapshot.targetId();targetName=snapshot.targetName();projectName=snapshot.projectName();version=snapshot.version();runStatus=snapshot.status();elapsedMilliseconds=snapshot.elapsedMilliseconds();revision=snapshot.revision();
    }
    private void clearRun(){runId="";address="";targetId="";targetName="";projectName="";version="";runStatus="";elapsedMilliseconds=0;revision=0;running=false;connecting=false;startPending=false;startFailed=false;stoppedNanos=0;finishQueued=false;queuedFinishCallback=null;targetTracker.reset();runTimer.reset();}
    private void readRun(JsonObject o){applySnapshot(parseRun(o));}
    public void fetch(){
        if(busy){message="Дождитесь завершения запроса";return;}
        if(!hasStoredSession()){message="Сначала привяжите аккаунт";return;}
        message="Проверяем задание...";
        submit(()->{try{applySnapshot(parseRun(request("GET","/mod/runs/current",null,true)));message=runStatus.equals("interrupted")?"Предыдущая попытка прервана. Начните её заново.":runStatus.equals("running")?"Забег можно продолжить": "Задание загружено";}catch(NoActiveRunException noRun){clearRun();message=noRun.getMessage();}});
    }
    public void beginTargetTracking(int initialInventoryCount){
        initialTargetCount=initialInventoryCount;
        targetTracker.arm(runId,targetId,initialInventoryCount);
    }
    /** Inventory observations are accepted even while another network operation is in flight. */
    public TargetItemTracker.Observation observeTarget(int targetInventoryCount){
        return targetTracker.observe(targetId,targetInventoryCount);
    }
    public long elapsedNowMilliseconds(){return runTimer.elapsedMillis();}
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
    public RunSnapshot fetchRealtimeSnapshotOrNull() throws Exception {
        try{return parseRun(request("GET","/mod/runs/current",null,true));}catch(NoActiveRunException noRun){return null;}
    }
    public void applyRealtimeSnapshot(RunSnapshot snapshot){if(snapshot==null)clearRun();else applySnapshot(snapshot);}
    public void clearLocalSession(String notice){
        synchronized(sessionLock){
            auth.logout();nickname="";clearRun();tokenApi="";
            try{persistSessionLocked();}catch(Exception ignored){}
            message=notice;
        }
    }
    public void event(String type){ event(type, null); }

    public void finish(java.util.function.LongConsumer onFinished){
        event("finish", onFinished);
    }

    private void event(String type, java.util.function.LongConsumer onFinished){
        long sentAt=System.nanoTime();
        if(type.equals("finish")){
            runTimer.finish();stoppedNanos=sentAt;
            if(busy){finishQueued=true;queuedFinishCallback=onFinished;message="Связь занята. Подтверждаем завершение...";return;}
        }
        if(busy)return;
        String id=runId,target=targetId;
        IdempotentEventLedger.EventType ledgerType=switch(type){
            case "start" -> IdempotentEventLedger.EventType.START;
            case "finish" -> IdempotentEventLedger.EventType.FINISH;
            case "disconnect" -> IdempotentEventLedger.EventType.DISCONNECT;
            default -> IdempotentEventLedger.EventType.HEARTBEAT;
        };
        String eventId=eventLedger.eventId(ledgerType,id);
        if(type.equals("start")){runTimer.beginPending();startNanos=sentAt;stoppedNanos=0;startPending=true;startFailed=false;resetNotice="";message="Подтверждаем запуск забега...";}
        submit(()->{
            try {
                JsonObject b=new JsonObject();b.addProperty("eventId",eventId);b.addProperty("type",type);if(type.equals("finish"))b.addProperty("targetId",target);
                JsonObject result=null;java.io.IOException lastIo=null;
                for(int attempt=0;attempt<2;attempt++){
                    eventLedger.beginEventAttempt(ledgerType,id);
                    try{result=post("/mod/runs/"+id+"/events",b,true);lastIo=null;break;}
                    catch(java.io.IOException io){lastIo=io;if(!type.equals("start")&&!type.equals("finish"))throw io;if(attempt==0)Thread.sleep(500);}
                }
                if(result==null)throw lastIo;
                eventLedger.resolveEvent(ledgerType,id);
                String status=str(result,"status","");
                if(type.equals("start")){startPending=false;if(status.equals("running")){running=true;runStatus="running";long elapsed=result.has("elapsedMilliseconds")&&!result.get("elapsedMilliseconds").isJsonNull()?result.get("elapsedMilliseconds").getAsLong():0;elapsedMilliseconds=runTimer.confirmStart(elapsed);startNanos=System.nanoTime()-elapsed*1_000_000L;message="Забег начался";}else{startFailed=true;message="Забег не запущен: "+status;}}
                if(type.equals("disconnect")&&status.equals("running")){runTimer.pause();running=false;runStatus="running";message="Забег на паузе. Вернитесь на сервер, чтобы продолжить.";}
                else if(!status.equals("running")){running=false;connecting=false;if(!type.equals("start"))runId="";}
                if(!type.equals("start")&&!type.equals("disconnect"))message="Статус: "+status;
                if(onFinished != null && status.equals("finished")){
                    long seconds = result.has("seconds") && !result.get("seconds").isJsonNull()
                            ? result.get("seconds").getAsLong() : runTimer.elapsedMillis()/1000L;
                    onFinished.accept(seconds);
                }
            }catch(Exception e){
                if(e instanceof RemoteApiException)eventLedger.resolveEvent(ledgerType,id);
                if(type.equals("start")){startPending=false;startFailed=true;}else if(e instanceof RemoteApiException remote && (remote.code.equals("INVALID_RUN_TRANSITION")||remote.code.equals("RUN_NOT_FOUND")||remote.code.equals("RUN_PAUSED"))){running=false;resetNotice="Забег изменён или на паузе. Проверьте задание в меню.";}else if(type.equals("finish")&&e instanceof java.io.IOException&&eventLedger.eventAttempts(ledgerType,id)<4){finishQueued=true;queuedFinishCallback=onFinished;message="Связь потеряна. Повторяем подтверждение финиша…";}throw e;
            }
        });
    }
    public void reset(String reason){
        if(busy||runId.isEmpty())return;
        String previous=runId;
        if(!previous.equals(resetRunId)||!reason.equals(resetReason)){
            resetRunId=previous;resetReason=reason;resetRequestId=UUID.randomUUID().toString();
        }
        String requestId=resetRequestId;
        resetPending=true;resetNotice=reason.equals("death")?"Вы погибли. Сбрасываем попытку...":"Сбрасываем попытку...";
        submit(()->{try{
            JsonObject b=new JsonObject();b.addProperty("requestId",requestId);b.addProperty("reason",reason);
            JsonObject result;
            try{result=post("/mod/runs/"+previous+"/reset",b,true);}catch(java.io.IOException first){Thread.sleep(500);result=post("/mod/runs/"+previous+"/reset",b,true);}
            readRun(result);resetRunId="";resetRequestId="";resetReason="";running=false;connecting=false;startPending=false;startFailed=false;stoppedNanos=0;finishQueued=false;queuedFinishCallback=null;targetTracker.reset();runTimer.reset();
            resetNotice=reason.equals("death")?"Вы погибли: попытка сброшена. Начните задание заново.":"Попытка отменена. Задание можно начать заново.";
            message=resetNotice;
        }catch(Exception e){resetNotice="Не удалось сбросить попытку. Откройте меню задания.";throw e;}finally{resetPending=false;}});
    }

}


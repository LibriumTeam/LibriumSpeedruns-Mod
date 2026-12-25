package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.LibriumConfig;
import com.libriumteam.speedruns_mod.LibriumConfigStore;
import com.libriumteam.speedruns_mod.IdempotentEventLedger;
import com.libriumteam.speedruns_mod.LibriumApiClient;
import com.libriumteam.speedruns_mod.JdkHttpTransport;
import com.libriumteam.speedruns_mod.RunTimer;
import com.libriumteam.speedruns_mod.TargetItemTracker;
import com.libriumteam.speedruns_mod.RunData;
import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;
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
    private String access="", tokenApi="";
    private volatile String refresh="";
    private String resetRunId="", resetRequestId="", resetReason="";
    private volatile String device="";
    private volatile int loginGeneration;
    private volatile long accessUntil;
    private static final long MIN_POLL_INTERVAL_MS = 8_000;
    private volatile long nextPoll, pollEnd, lastPoll, pollInterval = MIN_POLL_INTERVAL_MS;
    public volatile String site=LibriumConfig.DEFAULT_SITE, api=LibriumConfig.DEFAULT_API, nickname="", code="", message="", runId="", address="", targetId="", targetName="", version="", projectName="", runStatus="", resetNotice="";
    public volatile boolean busy, connecting, running, startPending, startFailed, resetPending;
    public volatile long elapsedMilliseconds, revision;
    public volatile long startNanos, stoppedNanos;
    public volatile int initialTargetCount;
    private LibriumService() {
        apiClient = new LibriumApiClient(() -> api, () -> access, new JdkHttpTransport(), Duration.ofSeconds(15));
        load(); if (hasStoredSession()) restoreAccount();
    }
    private void load() {
        LibriumConfigStore.LoadResult loaded = configStore.load();
        LibriumConfig config = loaded.config();
        site = config.site(); api = config.api(); refresh = config.refreshToken(); tokenApi = config.tokenApi();
        message = loaded.notice();
        if (loaded.shouldSave()) {
            try { save(); } catch (Exception e) { message = "Ошибка сохранения настроек"; }
        }
    }
    private void save() throws Exception {
        configStore.save(new LibriumConfig(site, api, refresh, tokenApi));
    }
    private static String str(JsonObject o,String key,String fallback) { return o.has(key)&&!o.get(key).isJsonNull()?o.get(key).getAsString():fallback; }
    private JsonObject post(String path,JsonObject body,boolean auth) throws Exception { return request("POST",path,body,auth); }
    private JsonObject request(String method,String path,JsonObject body,boolean auth) throws Exception {
        if(auth) { synchronized(this) {
            if (System.currentTimeMillis() >= accessUntil) refresh();
            try { return requestLocked(method,path,body,true); }
            catch (RemoteApiException error) {
                if (error.status != 401) throw error;
                refresh();
                return requestLocked(method,path,body,true);
            }
        } }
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
    private synchronized void tokens(JsonObject o) throws Exception {
        String newAccess = str(o,"accessToken",""), newRefresh = str(o,"refreshToken","");
        if (newAccess.isEmpty() || newRefresh.isEmpty()) throw new IllegalStateException("Сервер не вернул данные для входа");
        long expiresIn = o.has("expiresIn") ? o.get("expiresIn").getAsLong() : 900;
        access = newAccess; refresh = newRefresh; tokenApi = api;
        accessUntil = System.currentTimeMillis() + Math.max(1, expiresIn - 15) * 1_000L;
        save();
    }
    private synchronized void refresh() throws Exception { if(refresh.isEmpty())throw new RemoteApiException("REAUTH_REQUIRED",401);JsonObject b=new JsonObject();b.addProperty("refreshToken",refresh);tokens(post("/mod/auth/refresh",b,false)); }
    private void readAccount() throws Exception {
        nickname = str(request("GET","/mod/auth/me",null,true),"nickname","");
        if (nickname.isBlank()) throw new IllegalStateException("Сервер не вернул имя аккаунта. Повторите проверку.");
        message = "Аккаунт привязан";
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
    static final class NoActiveRunException extends Exception {
        NoActiveRunException(){super("Нет задания. Зайдите на сайт и получите его.");}
    }
    private void submit(Checked task) {
        if (busy) return;
        busy=true;
        worker.submit(()->{
            try { task.run(); }
            catch(Exception e) {
                if (running) stoppedNanos=0;
                if (e instanceof RemoteApiException error && error.sessionExpired() && hasStoredSession()) {
                    LibriumRealtime.INSTANCE.onLoggedOut();
                    clearLocalSession("Привязка больше не действует. Привяжите аккаунт заново.");
                } else {
                    message=e instanceof NoActiveRunException ? e.getMessage() : e instanceof java.net.ConnectException ? "Нет связи с сервером Librium" : e instanceof HttpTimeoutException ? "Сервер Librium не ответил вовремя. Повторите запрос." : e instanceof java.io.IOException ? "Соединение с сервером Librium прервано. Проверьте адрес API и доступность сервера." : "Ошибка: "+e.getMessage();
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
        final int generation=++loginGeneration;
        code=""; device=""; lastPoll=0; message="Получаем код привязки...";
        submit(()->{
            JsonObject o;
            try {
                o = post("/mod/auth/device", null, false);
            } catch (RemoteApiException e) {
                if (e.status == 404)
                    throw new IllegalStateException("API привязки недоступен. Проверьте адрес API в настройках мода.");
                if (e.status == 429)
                    throw new IllegalStateException("Слишком много запросов кода. Попробуйте позже.");
                throw e;
            }
            if(generation!=loginGeneration)return;
            device=str(o,"deviceCode",""); code=str(o,"userCode","");
            if(device.isEmpty()||code.isEmpty())throw new IllegalStateException("Сервер не вернул код привязки");
            pollEnd=System.currentTimeMillis()+o.get("expiresIn").getAsLong()*1000;
            pollInterval=Math.max(MIN_POLL_INTERVAL_MS,o.get("interval").getAsLong()*1_000);
            nextPoll=System.currentTimeMillis()+pollInterval;
            message="Введите код на сайте и подтвердите привязку";
            openVerificationPage();
        });
    }
    public void openVerificationPage() {
        String target = site + "/speedruns/connect" + (code.matches("[A-F0-9]{8}") ? "?code=" + code : "");
        try { verificationBrowser.open(URI.create(target)); }
        catch(Exception e) { message="Откройте "+target+" вручную"; }
    }
    public void pollNow() {
        if (busy || device.isEmpty()) return;
        nextPoll = lastPoll == 0 ? 0 : lastPoll + pollInterval;
        poll();
    }
    public void cancelLogin() { ++loginGeneration; device=""; code=""; message="Привязка отменена"; }
    public void poll() {
        long now = System.currentTimeMillis();
        if(device.isEmpty()||busy)return;
        if(now>=pollEnd){device="";code="";message="Код истёк. Запросите новый.";return;}
        if(now<nextPoll)return;
        lastPoll = now;
        nextPoll = now + pollInterval;
        message="Проверяем подтверждение на сайте…";
        final int generation=loginGeneration;
        final String currentDevice=device;
        submit(()->{
            JsonObject b=new JsonObject();b.addProperty("deviceCode",currentDevice);
            JsonObject o;
            try { o=post("/mod/auth/token",b,false); }
            catch (RemoteApiException error) {
                if (generation != loginGeneration) return;
                if (error.status == 410 || error.code.equals("CONSUMED")) {
                    device="";code="";message="Код истёк или уже использован. Запросите новый.";
                    return;
                }
                if (error.status == 429) {
                    nextPoll = System.currentTimeMillis() + 30_000;
                    lastPoll = nextPoll - pollInterval;
                    message="Запросов слишком много. Повторим проверку через 30 секунд.";
                    return;
                }
                throw error;
            }
            if(generation!=loginGeneration)return;
            String status=str(o,"status","");
            if(status.equals("approved")){tokens(o);device="";code="";LibriumRealtime.INSTANCE.onAuthenticated();readAccount();}
            else if(status.equals("denied")){device="";code="";message="Привязка отклонена на сайте";}
            else if(status.equals("pending")){message="Ожидаем подтверждения на сайте";}
            else {throw new IllegalStateException("Сервер вернул неизвестный статус привязки");}
        });
    }
    public void logout(){submit(()->{post("/mod/auth/logout",null,true);LibriumRealtime.INSTANCE.onLoggedOut();synchronized(this){refresh="";tokenApi="";access="";accessUntil=0;nickname="";runId="";targetTracker.reset();runTimer.reset();save();}message="Вы вышли";});}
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
    public boolean hasStoredSession(){return !refresh.isEmpty();}
    public synchronized RealtimeCredentials realtimeCredentials() throws Exception { return realtimeCredentials(false); }
    public synchronized RealtimeCredentials realtimeCredentials(boolean forceRefresh) throws Exception {
        if(refresh.isEmpty())throw new RemoteApiException("REAUTH_REQUIRED",401);
        if(forceRefresh||access.isEmpty()||System.currentTimeMillis()>=accessUntil-60_000L)refresh();
        if(access.isEmpty())throw new RemoteApiException("REAUTH_REQUIRED",401);
        URI base=URI.create(api);
        String scheme="https".equalsIgnoreCase(base.getScheme())?"wss":"ws";
        String path=base.getRawPath();if(path==null)path="";while(path.endsWith("/"))path=path.substring(0,path.length()-1);
        return new RealtimeCredentials(scheme+"://"+base.getRawAuthority()+path+"/realtime",access,accessUntil);
    }
    public RunSnapshot fetchRealtimeSnapshotOrNull() throws Exception {
        try{return parseRun(request("GET","/mod/runs/current",null,true));}catch(NoActiveRunException noRun){return null;}
    }
    public void applyRealtimeSnapshot(RunSnapshot snapshot){if(snapshot==null)clearRun();else applySnapshot(snapshot);}
    public void clearLocalSession(String notice){
        synchronized(this){access="";accessUntil=0;refresh="";tokenApi="";nickname="";clearRun();try{save();}catch(Exception ignored){}message=notice;}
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


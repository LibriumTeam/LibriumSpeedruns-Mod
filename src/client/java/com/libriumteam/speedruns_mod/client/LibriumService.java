package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.LibriumConfig;
import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;

/** All network and credential operations are serialized away from the render thread. */
public final class LibriumService {
    public static final LibriumService INSTANCE = new LibriumService();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r,"librium-api"); t.setDaemon(true); return t; });
    // Local dev proxies such as Next.js drop cleartext h2c upgrade requests without a response.
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();
    private final Path file = FabricLoader.getInstance().getConfigDir().resolve("librium-speedruns.json");
    private String access="", refresh="", tokenApi="";
    private String resetRunId="", resetRequestId="", resetReason="";
    private volatile String device="";
    private volatile int loginGeneration;
    private long accessUntil;
    private volatile long nextPoll, pollEnd;
    public volatile String site=LibriumConfig.DEFAULT_SITE, api=LibriumConfig.DEFAULT_API, nickname="", code="", message="", runId="", address="", targetId="", targetName="", version="", projectName="", runStatus="", resetNotice="";
    public volatile boolean busy, connecting, running, startPending, startFailed, resetPending;
    public volatile long elapsedMilliseconds;
    public volatile long startNanos, stoppedNanos;
    public volatile int initialTargetCount;
    private LibriumService() { load(); if (!refresh.isEmpty()) submit(this::restore); }
    private void load() {
        try {
            boolean exists = Files.exists(file);
            String rawSite = LibriumConfig.DEFAULT_SITE, rawApi = LibriumConfig.DEFAULT_API, rawRefresh = "", rawTokenApi = "";
            if (exists) {
                JsonObject config = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                rawSite = str(config, "site", rawSite);
                rawApi = str(config, "api", rawApi);
                rawRefresh = str(config, "refreshToken", "");
                rawTokenApi = str(config, "tokenApi", "");
            }
            LibriumConfig config = new LibriumConfig(rawSite, rawApi, rawRefresh, rawTokenApi);
            boolean credentialsDropped = !rawRefresh.isEmpty() && config.refreshToken().isEmpty();
            boolean changed = !exists || !config.site().equals(rawSite) || !config.api().equals(rawApi)
                    || !config.refreshToken().equals(rawRefresh) || !config.tokenApi().equals(rawTokenApi);
            site = config.site(); api = config.api(); refresh = config.refreshToken(); tokenApi = config.tokenApi();
            if (credentialsDropped) message = "Адрес API изменился. Привяжите аккаунт заново.";
            if (changed) save();
        } catch (IllegalArgumentException e) {
            message = "Ошибка настроек: " + e.getMessage();
        } catch (Exception e) {
            message = "Ошибка чтения настроек";
        }
    }
    private void save() throws Exception {
        Files.createDirectories(file.getParent());
        JsonObject o = new JsonObject();
        o.addProperty("site", site);
        o.addProperty("api", api);
        o.addProperty("refreshToken", refresh);
        if (!tokenApi.isEmpty()) o.addProperty("tokenApi", tokenApi);
        Files.writeString(file, o.toString());
    }
    private static String str(JsonObject o,String key,String fallback) { return o.has(key)&&!o.get(key).isJsonNull()?o.get(key).getAsString():fallback; }
    private JsonObject post(String path,JsonObject body,boolean auth) throws Exception { return request("POST",path,body,auth); }
    private JsonObject request(String method,String path,JsonObject body,boolean auth) throws Exception {
        if(auth && System.currentTimeMillis()>=accessUntil) refresh();
        HttpRequest.Builder b=HttpRequest.newBuilder(URI.create(api+path)).timeout(Duration.ofSeconds(15)).header("Accept","application/json");
        if(auth)b.header("Authorization","Bearer "+access);
        if(method.equals("POST")) b.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body==null?"{}":body.toString())); else b.GET();
        HttpResponse<String> response=http.send(b.build(),HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()/100!=2) {
            String reason=""; try {reason=str(JsonParser.parseString(response.body()).getAsJsonObject(),"code","");} catch(Exception ignored) {}
            if(reason.equals("NO_ACTIVE_RUN")) throw new NoActiveRunException();
            if(reason.equals("ALREADY_STARTED")) throw new IllegalStateException("Забег уже начат. Проверьте его на сайте.");
            throw new RemoteApiException(reason,response.statusCode());
        }
        JsonObject envelope=JsonParser.parseString(response.body()).getAsJsonObject();
        if(!envelope.has("data")) throw new IllegalStateException("Некорректный ответ сервера");
        JsonElement data=envelope.get("data");return data.isJsonObject()?data.getAsJsonObject():new JsonObject();
    }
    private void tokens(JsonObject o) throws Exception { access=str(o,"accessToken","");refresh=str(o,"refreshToken","");tokenApi=refresh.isEmpty()?"":api;accessUntil=System.currentTimeMillis()+800_000;save(); }
    private void refresh() throws Exception { if(refresh.isEmpty())throw new IllegalStateException("Требуется вход");JsonObject b=new JsonObject();b.addProperty("refreshToken",refresh);tokens(post("/mod/auth/refresh",b,false)); }
    private void restore() throws Exception { refresh();nickname=str(request("GET","/mod/auth/me",null,true),"nickname",""); }
    private static final class RemoteApiException extends Exception {
        final String code;
        final int status;
        RemoteApiException(String code,int status){super("Сервер ответил: HTTP "+status);this.code=code;this.status=status;}
    }
    private static final class NoActiveRunException extends Exception {
        NoActiveRunException(){super("Нет задания. Зайдите на сайт и получите его.");}
    }
    private void submit(Checked task) { if(busy)return;busy=true;worker.submit(()->{try {task.run();} catch(Exception e){if(running)stoppedNanos=0;message=e instanceof NoActiveRunException ? e.getMessage() : e instanceof java.net.ConnectException ? "Нет связи с сервером Librium" : e instanceof HttpTimeoutException ? "Сервер Librium не ответил вовремя. Повторите запрос." : e instanceof java.io.IOException ? "Соединение с сервером Librium прервано. Проверьте адрес API и доступность сервера." : "Ошибка: "+e.getMessage();} finally {busy=false;}}); }
    @FunctionalInterface private interface Checked { void run() throws Exception; }
    public void login() {
        if (busy) return;
        final int generation=++loginGeneration;
        code=""; device=""; message="Получаем код привязки...";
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
            nextPoll=System.currentTimeMillis()+Math.max(8,o.get("interval").getAsLong())*1000;
            message="Введите код на сайте и подтвердите привязку";
            openVerificationPage();
        });
    }
    public void openVerificationPage() {
        try { com.mojang.blaze3d.Blaze3D.openUri(URI.create(site+"/speedruns/connect")); }
        catch(Exception e) { message="Откройте "+site+"/speedruns/connect вручную"; }
    }
    public void pollNow() { nextPoll=0; }
    public void cancelLogin() { ++loginGeneration; device=""; code=""; message="Привязка отменена"; }
    public void poll() {
        if(device.isEmpty()||busy||System.currentTimeMillis()<nextPoll)return;
        nextPoll=System.currentTimeMillis()+8000;
        if(System.currentTimeMillis()>pollEnd){device="";code="";message="Код истёк. Запросите новый.";return;}
        final int generation=loginGeneration;
        final String currentDevice=device;
        submit(()->{
            JsonObject b=new JsonObject();b.addProperty("deviceCode",currentDevice);
            JsonObject o=post("/mod/auth/token",b,false);
            if(generation!=loginGeneration)return;
            String status=str(o,"status","");
            if(status.equals("approved")){tokens(o);device="";code="";nickname=str(request("GET","/mod/auth/me",null,true),"nickname","");message="Аккаунт привязан";}
            else if(status.equals("denied")){device="";code="";message="Привязка отклонена на сайте";}
            else if(status.equals("pending")){message="Ожидаем подтверждения на сайте";}
        });
    }
    public void logout(){submit(()->{post("/mod/auth/logout",null,true);refresh="";tokenApi="";access="";nickname="";runId="";save();message="Вы вышли";});}
    private void readRun(JsonObject o){
        String id=str(o,"runId","");String server=str(o,"address","");String target=str(o,"targetId","");
        if(id.isEmpty()||server.isEmpty()||target.isEmpty())throw new IllegalStateException("Сервер вернул неполное задание");
        address=server;targetId=target;targetName=str(o,"targetName",target);projectName=str(o,"projectName","Сервер Minecraft");version=str(o,"minecraftVersion","");runStatus=str(o,"status","");
        elapsedMilliseconds=o.has("elapsedMilliseconds")&&!o.get("elapsedMilliseconds").isJsonNull()?o.get("elapsedMilliseconds").getAsLong():0;runId=id;
    }
    public void fetch(){
        if(busy){message="Дождитесь завершения запроса";return;}
        runId=""; address=""; targetId=""; targetName=""; projectName=""; version="";
        if(nickname.isEmpty()){message="Сначала привяжите аккаунт";return;}
        message="Проверяем задание...";
        submit(()->{readRun(request("GET","/mod/runs/current",null,true));message=runStatus.equals("interrupted")?"Предыдущая попытка прервана. Начните её заново.":runStatus.equals("running")?"Забег можно продолжить": "Задание загружено";});
    }
    public void event(String type){ event(type, null); }

    public void finish(java.util.function.LongConsumer onFinished){
        event("finish", onFinished);
    }

    private void event(String type, java.util.function.LongConsumer onFinished){
        if(busy)return;
        String id=runId,target=targetId;long sentAt=System.nanoTime();
        if(type.equals("start")){startNanos=sentAt;stoppedNanos=0;startPending=true;startFailed=false;resetNotice="";message="Подтверждаем запуск забега...";}
        if(type.equals("finish"))stoppedNanos=sentAt;
        submit(()->{
            try {
                JsonObject b=new JsonObject();b.addProperty("eventId",UUID.randomUUID().toString());b.addProperty("type",type);if(type.equals("finish"))b.addProperty("targetId",target);
                JsonObject result;
                try {result=post("/mod/runs/"+id+"/events",b,true);}
                catch(java.io.IOException first){
                    if(!type.equals("start"))throw first;
                    Thread.sleep(500);
                    result=post("/mod/runs/"+id+"/events",b,true);
                }
                String status=str(result,"status","");
                if(type.equals("start")){startPending=false;if(status.equals("running")){running=true;runStatus="running";long elapsed=result.has("elapsedMilliseconds")?result.get("elapsedMilliseconds").getAsLong():0;startNanos=System.nanoTime()-elapsed*1_000_000L;message="Забег начался";}else{startFailed=true;message="Забег не запущен: "+status;}}
                if(type.equals("disconnect")&&status.equals("running")){running=false;runStatus="running";message="Забег на паузе. Вернитесь на сервер, чтобы продолжить.";}
                else if(!status.equals("running")){running=false;connecting=false;if(!type.equals("start"))runId="";}
                if(!type.equals("start")&&!type.equals("disconnect"))message="Статус: "+status;
                if(onFinished != null && status.equals("finished")){
                    long seconds = result.has("seconds") && !result.get("seconds").isJsonNull()
                            ? result.get("seconds").getAsLong() : (sentAt-startNanos)/1_000_000_000L;
                    onFinished.accept(seconds);
                }
            }catch(Exception e){if(type.equals("start")){startPending=false;startFailed=true;}else if(e instanceof RemoteApiException remote && (remote.code.equals("INVALID_RUN_TRANSITION")||remote.code.equals("RUN_NOT_FOUND")||remote.code.equals("RUN_PAUSED"))){running=false;resetNotice="Забег изменён или на паузе. Проверьте задание в меню.";}throw e;}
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
            readRun(result);resetRunId="";resetRequestId="";resetReason="";running=false;connecting=false;startPending=false;startFailed=false;stoppedNanos=0;
            resetNotice=reason.equals("death")?"Вы погибли: попытка сброшена. Начните задание заново.":"Попытка отменена. Задание можно начать заново.";
            message=resetNotice;
        }catch(Exception e){resetNotice="Не удалось сбросить попытку. Откройте меню задания.";throw e;}finally{resetPending=false;}});
    }

}


package com.libriumteam.speedruns_mod.client;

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
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Path file = FabricLoader.getInstance().getConfigDir().resolve("librium-speedruns.json");
    private String access="", refresh="", device="";
    private long accessUntil, nextPoll, pollEnd;
    public volatile String site="https://libriumhub.com", api="https://libriumhub.com/api/speedruns", nickname="", code="", message="", runId="", address="", targetId="", targetName="", version="";
    public volatile boolean busy, connecting, running;
    public volatile long startNanos, stoppedNanos;
    public volatile int initialTargetCount;
    private LibriumService() { load(); if (!refresh.isEmpty()) submit(this::restore); }
    private void load() { try { if(Files.exists(file)) { JsonObject o=JsonParser.parseString(Files.readString(file)).getAsJsonObject(); site=str(o,"site",site); api=str(o,"api",api); refresh=str(o,"refreshToken",""); } } catch(Exception e) { message="Ошибка чтения настроек"; } }
    private void save() throws Exception { Files.createDirectories(file.getParent()); JsonObject o=new JsonObject();o.addProperty("site",site);o.addProperty("api",api);o.addProperty("refreshToken",refresh);Files.writeString(file,o.toString()); }
    private static String str(JsonObject o,String key,String fallback) { return o.has(key)&&!o.get(key).isJsonNull()?o.get(key).getAsString():fallback; }
    private JsonObject post(String path,JsonObject body,boolean auth) throws Exception { return request("POST",path,body,auth); }
    private JsonObject request(String method,String path,JsonObject body,boolean auth) throws Exception {
        if(auth && System.currentTimeMillis()>=accessUntil) refresh();
        HttpRequest.Builder b=HttpRequest.newBuilder(URI.create(api+path)).timeout(Duration.ofSeconds(15)).header("Accept","application/json");
        if(auth)b.header("Authorization","Bearer "+access);
        if(method.equals("POST")) b.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body==null?"{}":body.toString())); else b.GET();
        HttpResponse<String> response=http.send(b.build(),HttpResponse.BodyHandlers.ofString());
        JsonObject envelope=JsonParser.parseString(response.body()).getAsJsonObject();
        if(response.statusCode()/100!=2 || !envelope.has("data")) throw new IllegalStateException("HTTP "+response.statusCode()+" "+response.body());
        JsonElement data=envelope.get("data");return data.isJsonObject()?data.getAsJsonObject():new JsonObject();
    }
    private void tokens(JsonObject o) throws Exception { access=str(o,"accessToken","");refresh=str(o,"refreshToken","");accessUntil=System.currentTimeMillis()+800_000;save(); }
    private void refresh() throws Exception { if(refresh.isEmpty())throw new IllegalStateException("Требуется вход");JsonObject b=new JsonObject();b.addProperty("refreshToken",refresh);tokens(post("/mod/auth/refresh",b,false)); }
    private void restore() throws Exception { refresh();nickname=str(request("GET","/mod/auth/me",null,true),"nickname",""); }
    private void submit(Checked task) { if(busy)return;busy=true;worker.submit(()->{try {task.run();} catch(Exception e){if(running)stoppedNanos=0;message="Ошибка: "+e.getMessage();} finally {busy=false;}}); }
    @FunctionalInterface private interface Checked { void run() throws Exception; }
    public void login() { submit(()->{JsonObject o=post("/mod/auth/device",null,false);device=str(o,"deviceCode","");code=str(o,"userCode","");pollEnd=System.currentTimeMillis()+600_000;nextPoll=0;message="Подтвердите код на сайте";java.awt.Desktop.getDesktop().browse(URI.create(site+"/speedruns/connect"));}); }
    public void poll() { if(device.isEmpty()||busy||System.currentTimeMillis()<nextPoll)return;nextPoll=System.currentTimeMillis()+6000; if(System.currentTimeMillis()>pollEnd){device="";code="";message="Код истёк";return;}submit(()->{JsonObject b=new JsonObject();b.addProperty("deviceCode",device);JsonObject o=post("/mod/auth/token",b,false);String status=str(o,"status","");if(status.equals("approved")){tokens(o);device="";code="";nickname=str(request("GET","/mod/auth/me",null,true),"nickname","");message="Устройство подключено";} else if(status.equals("denied")){device="";code="";message="Вход отклонён";}}); }
    public void logout(){submit(()->{post("/mod/auth/logout",null,true);refresh="";access="";nickname="";runId="";save();message="Вы вышли";});}
    public void fetch(){submit(()->{JsonObject o=request("GET","/mod/runs/current",null,true);runId=str(o,"runId","");address=str(o,"address","");targetId=str(o,"targetId","");targetName=str(o,"targetName",targetId);version=str(o,"minecraftVersion","");message="Задание загружено";});}
    public void event(String type){String id=runId, target=targetId; long sentAt=System.nanoTime(); if(type.equals("finish")) stoppedNanos=sentAt; submit(()->{JsonObject b=new JsonObject();b.addProperty("eventId",UUID.randomUUID().toString());b.addProperty("type",type);if(type.equals("finish"))b.addProperty("targetId",target);JsonObject result=post("/mod/runs/"+id+"/events",b,true);String status=str(result,"status","");if(type.equals("start")&&status.equals("running")){running=true;startNanos=sentAt;stoppedNanos=0;}if(!status.equals("running")){running=false;connecting=false;if(!type.equals("start"))runId="";}message="Статус: "+status;});}
}


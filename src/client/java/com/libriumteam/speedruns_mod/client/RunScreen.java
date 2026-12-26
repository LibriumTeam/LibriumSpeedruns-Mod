package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.CompatId;
import com.libriumteam.speedruns_mod.client.compat.CompatScreen;
import com.libriumteam.speedruns_mod.client.compat.GuiCompat;
import com.libriumteam.speedruns_mod.client.compat.ItemCompat;
import com.libriumteam.speedruns_mod.client.compat.UiGraphics;
import java.util.concurrent.CompletableFuture;
import java.util.List;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.FaviconTexture;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** A read-only preview of the run created on the Librium website. */
public class RunScreen extends CompatScreen {
    private final Screen parent;
    private final LibriumService s=LibriumService.INSTANCE;
    private final ServerStatusPinger pinger=new ServerStatusPinger();
    private ServerData server;
    private FaviconTexture icon;
    private byte[] lastIcon;
    private Button connect, retry, reset;
    private volatile boolean removed;
    private String serverKey="";
    private int top;
    private long pingStarted;
    private long nextAssignmentCheck, assignmentCheckUntil;
    public RunScreen(Screen parent){super(Component.literal("Ваше задание"));this.parent=parent;}
    @Override protected void init(){
        removed=false;top=Math.max(8,Math.min(height/2-116,height-236));
        connect=addRenderableWidget(Button.builder(Component.literal("Начать и подключиться"),b->{if(s.runStatus().equals("interrupted"))s.reset("cancel");else LibriumScreen.connect(this);}).bounds(width/2-110,top+140,220,20).build());
        addRenderableWidget(Button.builder(Component.literal("Получить задание"),b->{
            LibriumScreen.openSite(s.site+"/speedruns/start");
            if (s.hasStoredSession() && s.runId().isEmpty()) {
                nextAssignmentCheck = System.currentTimeMillis() + 5_000;
                assignmentCheckUntil = nextAssignmentCheck + 90_000;
            }
        }).bounds(width/2-110,top+164,220,20).build());
        retry=addRenderableWidget(Button.builder(Component.literal("Обновить задание"),b->{clearServer();s.fetch();}).bounds(width/2-110,top+188,108,20).build());
        reset=addRenderableWidget(Button.builder(Component.literal("Сбросить"),b->ClientCompat.setScreen(minecraft,new ConfirmScreen(yes->{ClientCompat.setScreen(minecraft,this);if(yes)s.reset("cancel");},Component.literal("Отменить попытку?"),Component.literal("Время обнулится. Это задание можно начать заново.")))).bounds(width/2+2,top+188,108,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b->onClose()).bounds(width/2-110,top+212,220,20).build());
        updateButtons();
    }
    private void updateButtons(){RunStateOwner.Snapshot run=s.runSnapshot();connect.active=!s.busy&&run.hasRun()&&!run.address().isEmpty();connect.setMessage(Component.literal(run.status().equals("interrupted")?"Подготовить новую попытку":run.status().equals("running")?"Продолжить и подключиться":"Начать и подключиться"));retry.active=!s.busy;reset.active=!s.busy&&run.hasRun()&&run.status().equals("running");}
    @Override public void tick(){
        super.tick();updateButtons();pinger.tick();
        long now = System.currentTimeMillis();
        RunStateOwner.Snapshot run=s.runSnapshot();
        if (!run.hasRun() || !s.hasStoredSession()) assignmentCheckUntil = 0;
        if (now < assignmentCheckUntil && now >= nextAssignmentCheck && !s.busy) {
            nextAssignmentCheck = now + 5_000;
            s.fetch();
        }
        String nextServerKey=run.runId()+"|"+run.address()+"|"+run.targetId();
        if(!nextServerKey.equals(serverKey)){clearServer();serverKey=nextServerKey;}
        if(server==null&&!s.busy&&run.hasRun()){
            ServerData data=ClientCompat.createServerData(run.projectName(),run.address());ClientCompat.setServerState(data,ClientCompat.ServerPingState.PINGING);server=data;pingStarted=System.currentTimeMillis();
            icon=FaviconTexture.forServer(minecraft.getTextureManager(),run.address());
            CompletableFuture.runAsync(()->{
                Thread thread=Thread.currentThread();
                ClassLoader previous=thread.getContextClassLoader();
                try{
                    // Mojang discovers its address checker with ServiceLoader; the common
                    // pool otherwise uses a different loader from Fabric's game classes.
                    thread.setContextClassLoader(net.minecraft.client.multiplayer.resolver.ServerNameResolver.class.getClassLoader());
                    if(!removed)ClientCompat.pingServer(pinger,data,()->{},()->minecraft.execute(()->ClientCompat.setServerState(data,data.protocol==net.minecraft.SharedConstants.getProtocolVersion()?ClientCompat.ServerPingState.SUCCESSFUL:ClientCompat.ServerPingState.INCOMPATIBLE)));
                }catch(Exception | LinkageError e){ClientCompat.setServerState(data,ClientCompat.ServerPingState.UNREACHABLE);}
                finally{thread.setContextClassLoader(previous);}
            });
        }
        if(server!=null)ClientCompat.pollServerPing(server);
        if(server!=null&&ClientCompat.serverState(server)==ClientCompat.ServerPingState.PINGING&&System.currentTimeMillis()-pingStarted>15000)ClientCompat.setServerState(server,ClientCompat.ServerPingState.UNREACHABLE);
        if(server!=null&&icon!=null&&!java.util.Arrays.equals(lastIcon,server.getIconBytes())){
            byte[] bytes=server.getIconBytes();lastIcon=bytes;try {if(bytes==null)icon.clear();else icon.upload(NativeImage.read(bytes));}catch(Exception e){icon.clear();}
        }
    }
    private void clearServer(){server=null;pinger.removeAll();if(icon!=null){icon.close();icon=null;}lastIcon=null;}
    @Override public void removed(){removed=true;clearServer();}
    @Override protected void renderScreen(UiGraphics g,int mx,int my,float delta){
        g.centeredText(font,title,width/2,top,0xffffffff);
        var realtime=LibriumRealtime.INSTANCE;
        if(realtime.state()!=com.libriumteam.speedruns_mod.RealtimeState.CONNECTED && s.hasStoredSession()){
            var state = realtime.state();
            int color = state == com.libriumteam.speedruns_mod.RealtimeState.RECONNECTING || state == com.libriumteam.speedruns_mod.RealtimeState.MANUAL_SYNC ? 0xffffdd66 : 0xffff9999;
            g.centeredText(font,realtime.stateMessage(),width/2,top+12,color);
        }
        RunStateOwner.Snapshot run=s.runSnapshot();
        if(s.busy&&!run.hasRun()){g.centeredText(font,"Проверяем задание...",width/2,top+55,0xffdddddd);return;}
        if(!run.hasRun()){var lines=font.split(Component.literal(s.message),Math.min(width-20,260));for(int i=0;i<lines.size();i++)g.centeredText(font,lines.get(i),width/2,top+50+i*10,0xffdddddd);return;}
        int left=width/2-110,right=left+220;
        g.fill(left,top+18,right,top+70,0xaa171717);
        CompatId image=icon!=null&&lastIcon!=null
                ?CompatId.fromNamespaceAndPath(icon.textureLocation().getNamespace(),icon.textureLocation().getPath())
                :CompatId.withDefaultNamespace("textures/misc/unknown_server.png");
        GuiCompat.drawTexture(g,image,left+4,top+25,32,32);
        // Match the vanilla server-list entry: name, formatted MOTD, online and ping.
        int statusWidth=server!=null&&server.status!=null?font.width(server.status):0;
        if(server!=null&&ClientCompat.serverState(server)==ClientCompat.ServerPingState.INCOMPATIBLE&&server.version!=null)statusWidth=font.width(server.version);
        String serverName=font.plainSubstrByWidth(run.projectName(),Math.max(25,160-statusWidth));
        g.text(font,serverName,left+40,top+22,0xffffffff);
        String signal="pinging_1";
        if(server!=null){
            if(ClientCompat.serverState(server)==ClientCompat.ServerPingState.UNREACHABLE) signal="unreachable";
            else if(ClientCompat.serverState(server)==ClientCompat.ServerPingState.INCOMPATIBLE) signal="incompatible";
            else if(server.players!=null){
                long ping=server.ping;
                signal=ping<0?"pinging_1":ping<150?"ping_5":ping<300?"ping_4":ping<600?"ping_3":ping<1000?"ping_2":"ping_1";
            }
            Component status=ClientCompat.serverState(server)==ClientCompat.ServerPingState.INCOMPATIBLE&&server.version!=null?server.version:server.status;
            if(status!=null){
                int color=ClientCompat.serverState(server)==ClientCompat.ServerPingState.INCOMPATIBLE?0xffff5555:0xffaaaaaa;
                g.text(font,status,right-16-font.width(status),top+22,color);
            }
            if(server.motd!=null){
                var lines=font.split(server.motd,174);
                for(int i=0;i<Math.min(2,lines.size());i++)g.text(font,lines.get(i),left+40,top+34+i*10,0xffaaaaaa);
            }
        }
        CompatId signalIcon=CompatId.withDefaultNamespace("server_list/"+signal);
        GuiCompat.drawSprite(g,signalIcon,right-12,top+22,10,8);
        if(server!=null&&server.playerList!=null&&!server.playerList.isEmpty()&&mx>=right-18-statusWidth&&mx<right-12&&my>=top+22&&my<top+32){
            g.setComponentTooltipForNextFrame(font,server.playerList,mx,my);
        }else if(mx>=right-12&&mx<right-2&&my>=top+22&&my<top+32&&server!=null){
            String tooltip=ClientCompat.serverState(server)==ClientCompat.ServerPingState.INCOMPATIBLE?"Версия сервера отличается":server.ping>=0?server.ping+" ms":"Нет ответа";
            g.setTooltipForNextFrame(font,Component.literal(tooltip),mx,my);
        }
        g.centeredText(font,"Цель: получить предмет",width/2,top+78,0xffdddddd);
        var item=TargetItem.resolve(run.targetId(),run.version());
        drawTarget(g, item, width/2-8, top+92);
        g.centeredText(font,TargetItem.name(run.targetId(),run.targetName(),run.version()),width/2,top+111,0xffffdd66);
        long seconds=run.elapsedMilliseconds()/1000;
        String version=item==Items.AIR?"Предмет отсутствует в этой версии Minecraft":run.status().equals("running")?String.format("Пауза %02d:%02d:%02d • смерть/отмена — сброс",seconds/3600,seconds/60%60,seconds%60):"Смерть или отмена сбрасывают попытку";
        g.centeredText(font,version,width/2,top+124,0xffaaaaaa);
    }
    private void drawTarget(UiGraphics graphics, net.minecraft.world.item.Item item, int x, int y) {
        if (item == Items.AIR) {
            // Unknown id or missing in this Minecraft version: keep the barrier icon; the
            // "Предмет отсутствует в этой версии Minecraft" notice is rendered separately.
            MenuIcons.draw(graphics, MenuIcons.BARRIER, x, y);
            return;
        }
        if (ItemCompat.areComponentsBound(item)) {
            graphics.item(new ItemStack(item), x, y);
            return;
        }
        // Before any world is loaded/registry components are bound, render the item through its
        // version-specific compatibility preview instead of guessing a PNG name.
        ItemCompat.drawUnboundPreview(graphics, item, x, y);
    }

    @Override public void onClose(){ClientCompat.setScreen(minecraft,parent);}
}

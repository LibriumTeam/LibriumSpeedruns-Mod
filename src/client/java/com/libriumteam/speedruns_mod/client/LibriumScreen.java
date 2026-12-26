package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.CompatId;
import com.libriumteam.speedruns_mod.client.compat.CompatScreen;
import com.libriumteam.speedruns_mod.client.compat.CompatText;
import com.libriumteam.speedruns_mod.client.compat.UiGraphics;
import com.libriumteam.speedruns_mod.client.compat.WidgetCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import java.net.URI;

public class LibriumScreen extends CompatScreen {
    private final Screen parent;
    private final LibriumService s=LibriumService.INSTANCE;
    private Button account, taskButton, reconnect;
    private Object playerSkin;
    private int buttonX, buttonY;
    public LibriumScreen(Screen parent){super(CompatText.literal("Librium Speedruns"));this.parent=parent;}
    @Override protected void init(){
        buttonX=width/2-110;buttonY=height/2-48;
        playerSkin=ClientCompat.createSkinLookup(minecraft);
        account=addRenderableWidget(WidgetCompat.button(CompatText.empty(),b->{
            if (!s.nickname.isEmpty()) ClientCompat.setScreen(minecraft,new AccountScreen(this));
            else if (s.hasStoredSession()) s.restoreAccount();
            else {ClientCompat.setScreen(minecraft,new LinkAccountScreen(this));s.login();}
        },buttonX,buttonY,220,20));
        addRenderableWidget(WidgetCompat.button(CompatText.literal("Открыть сайт Librium"),b->openSite(s.site+"/speedruns/start"),buttonX,buttonY+24,220,20));
        taskButton=addRenderableWidget(WidgetCompat.button(CompatText.literal("Ваше задание"),b->openRun(this),buttonX,buttonY+48,220,20));
        addRenderableWidget(WidgetCompat.button(CompatText.translatable("gui.back"),b->onClose(),buttonX,buttonY+72,220,20));
        reconnect=addRenderableWidget(WidgetCompat.button(CompatText.literal("Подключить этот клиент"),b->{if(LibriumRealtime.INSTANCE.state()==com.libriumteam.speedruns_mod.RealtimeState.SESSION_SUPERSEDED)LibriumRealtime.INSTANCE.resumeAfterSuperseded();else LibriumRealtime.INSTANCE.retry();},buttonX,buttonY+96,220,20));
        updateAccount();
    }
    private void updateAccount(){
        if (account != null) {
            WidgetCompat.setMessage(account,CompatText.literal(!s.nickname.isEmpty() ? s.nickname : s.hasStoredSession() ? "Проверить аккаунт" : "Привязать аккаунт"));
            WidgetCompat.setActive(account,!s.busy);
        }
        if (reconnect != null) {
            var state = LibriumRealtime.INSTANCE.state();
            boolean available = s.hasStoredSession() && (state.canRetry() || state == com.libriumteam.speedruns_mod.RealtimeState.SESSION_SUPERSEDED);
            WidgetCompat.setVisible(reconnect, available);
            WidgetCompat.setActive(reconnect, available);
            WidgetCompat.setMessage(reconnect,CompatText.literal(state.action()));
        }
    }
    @Override public void tick(){super.tick();updateAccount();}
    public static void openRun(Screen parent){
        LibriumService s = LibriumService.INSTANCE;
        RunStateOwner.Snapshot run = s.runSnapshot();
        if (s.busy) return;
        if (!run.locallyActive() && !s.connecting && !run.startPending()) s.fetch();
        ClientCompat.setScreen(Minecraft.getInstance(),new RunScreen(parent));
    }
    public static void connect(Screen parent){
        LibriumService s=LibriumService.INSTANCE;
        RunStateOwner.Snapshot run=s.runSnapshot();
        if(!run.hasRun()||run.address().isEmpty()){s.message="Сначала загрузите задание";return;}
        s.startFailed=false;
        Minecraft mc=Minecraft.getInstance();
        ServerAddress expected=ServerAddress.parseString(run.address());
        ServerData current=mc.getCurrentServer();
        if(mc.player!=null&&mc.level!=null&&current!=null){
            ServerAddress joined=ServerAddress.parseString(current.ip);
            if(expected.getHost().equalsIgnoreCase(joined.getHost())&&expected.getPort()==joined.getPort()){
                s.connecting=!s.running();
                ClientCompat.setScreen(mc,null);
                return;
            }
        }
        s.connecting=true;
        ServerData data=ClientCompat.createServerData("Librium Speedruns",run.address());
        ClientCompat.startConnecting(parent,mc,expected,data);
    }
    @Override protected void renderScreen(UiGraphics g,int mx,int my,float delta){
        g.centeredText(font,title,width/2,Math.max(8,buttonY-42),0xffffffff);
        g.centeredText(font,s.nickname.isEmpty()?"Аккаунт не привязан":"Подключённый аккаунт",width/2,Math.max(20,buttonY-27),0xffdddddd);
        var realtimeState=LibriumRealtime.INSTANCE.state();
        int realtimeColor=switch (realtimeState) {
            case CONNECTED -> 0xff66dd88;
            case RECONNECTING, CONNECTING, MANUAL_SYNC -> 0xffffdd66;
            default -> 0xffff8888;
        };
        if (s.hasStoredSession()) g.centeredText(font,LibriumRealtime.INSTANCE.stateMessage(),width/2,Math.max(32,buttonY-12),realtimeColor);
        if(s.nickname.isEmpty())drawIcon(g,account,MenuIcons.TRIPWIRE_HOOK);
        else ClientCompat.drawPlayerFace(g,playerSkin,iconX(account),WidgetCompat.y(account)+2,16);
        drawIcon(g,taskButton,MenuIcons.BLAZE_POWDER);
        RunStateOwner.Snapshot run=s.runSnapshot();
        if(run.hasRun())g.centeredText(font,run.address()+" • "+run.targetName(),width/2,buttonY+122,0xffffdd66);
        g.centeredText(font,CompatText.literal(s.message),width/2,height-16,0xffdddddd);
    }
    private int iconX(Button button){return Math.max(WidgetCompat.x(button)+3,WidgetCompat.x(button)+WidgetCompat.width(button)/2-font.width(WidgetCompat.message(button))/2-20);}
    private void drawIcon(UiGraphics g,Button button,CompatId texture){MenuIcons.draw(g,texture,iconX(button),WidgetCompat.y(button)+2);}
    static void openSite(String url){try {ClientCompat.openUri(URI.create(url));} catch(Exception e){LibriumService.INSTANCE.message="Не удалось открыть браузер";}}
    @Override public void onClose(){ClientCompat.setScreen(minecraft,parent);}
}

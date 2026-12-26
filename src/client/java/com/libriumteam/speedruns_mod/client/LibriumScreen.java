package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.CompatScreen;
import com.libriumteam.speedruns_mod.client.compat.UiGraphics;
import com.libriumteam.speedruns_mod.client.compat.WidgetCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.world.entity.player.PlayerSkin;
import java.util.function.Supplier;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import java.net.URI;

public class LibriumScreen extends CompatScreen {
    private final Screen parent;
    private final LibriumService s=LibriumService.INSTANCE;
    private Button account, taskButton, reconnect;
    private Supplier<PlayerSkin> playerSkin;
    private int buttonX, buttonY;
    public LibriumScreen(Screen parent){super(Component.literal("Librium Speedruns"));this.parent=parent;}
    @Override protected void init(){
        buttonX=width/2-110;buttonY=height/2-48;
        playerSkin=minecraft.getSkinManager().createLookup(minecraft.getGameProfile(), true);
        account=addRenderableWidget(Button.builder(Component.empty(),b->{
            if (!s.nickname.isEmpty()) ClientCompat.setScreen(minecraft,new AccountScreen(this));
            else if (s.hasStoredSession()) s.restoreAccount();
            else {ClientCompat.setScreen(minecraft,new LinkAccountScreen(this));s.login();}
        }).bounds(buttonX,buttonY,220,20).build());
        addRenderableWidget(Button.builder(Component.literal("Открыть сайт Librium"),b->openSite(s.site+"/speedruns/start")).bounds(buttonX,buttonY+24,220,20).build());
        taskButton=addRenderableWidget(Button.builder(Component.literal("Ваше задание"),b->openRun(this)).bounds(buttonX,buttonY+48,220,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b->onClose()).bounds(buttonX,buttonY+72,220,20).build());
        reconnect=addRenderableWidget(Button.builder(Component.literal("Подключить этот клиент"),b->{if(LibriumRealtime.INSTANCE.state()==com.libriumteam.speedruns_mod.RealtimeState.SESSION_SUPERSEDED)LibriumRealtime.INSTANCE.resumeAfterSuperseded();else LibriumRealtime.INSTANCE.retry();}).bounds(buttonX,buttonY+96,220,20).build());
        updateAccount();
    }
    private void updateAccount(){
        if (account != null) {
            account.setMessage(Component.literal(!s.nickname.isEmpty() ? s.nickname : s.hasStoredSession() ? "Проверить аккаунт" : "Привязать аккаунт"));
            account.active = !s.busy;
        }
        if (reconnect != null) {
            var state = LibriumRealtime.INSTANCE.state();
            boolean available = s.hasStoredSession() && (state.canRetry() || state == com.libriumteam.speedruns_mod.RealtimeState.SESSION_SUPERSEDED);
            WidgetCompat.setVisible(reconnect, available);
            reconnect.active = available;
            reconnect.setMessage(Component.literal(state.action()));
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
        ServerData data=new ServerData("Librium Speedruns",run.address(),ServerData.Type.OTHER);
        ConnectScreen.startConnecting(parent,mc,expected,data,false,null);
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
        else ClientCompat.drawPlayerFace(g,playerSkin.get(),iconX(account),account.getY()+2,16);
        drawIcon(g,taskButton,MenuIcons.BLAZE_POWDER);
        RunStateOwner.Snapshot run=s.runSnapshot();
        if(run.hasRun())g.centeredText(font,run.address()+" • "+run.targetName(),width/2,buttonY+122,0xffffdd66);
        g.centeredText(font,Component.literal(s.message),width/2,height-16,0xffdddddd);
    }
    private int iconX(Button button){return Math.max(button.getX()+3,button.getX()+button.getWidth()/2-font.width(button.getMessage())/2-20);}
    private void drawIcon(UiGraphics g,Button button,Identifier texture){MenuIcons.draw(g,texture,iconX(button),button.getY()+2);}
    static void openSite(String url){try {ClientCompat.openUri(URI.create(url));} catch(Exception e){LibriumService.INSTANCE.message="Не удалось открыть браузер";}}
    @Override public void onClose(){ClientCompat.setScreen(minecraft,parent);}
}

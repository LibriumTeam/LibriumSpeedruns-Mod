package com.libriumteam.speedruns_mod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.world.entity.player.PlayerSkin;
import java.util.function.Supplier;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.net.URI;

public class LibriumScreen extends Screen {
    private final Screen parent;
    private final LibriumService s=LibriumService.INSTANCE;
    private Button account, taskButton;
    private Supplier<PlayerSkin> playerSkin;
    private int buttonX, buttonY;
    public LibriumScreen(Screen parent){super(Component.literal("Librium Speedruns"));this.parent=parent;}
    @Override protected void init(){
        buttonX=width/2-110;buttonY=height/2-48;
        playerSkin=minecraft.getSkinManager().createLookup(minecraft.getGameProfile(), true);
        account=addRenderableWidget(Button.builder(Component.empty(),b->{
            if(s.nickname.isEmpty()){minecraft.setScreen(new LinkAccountScreen(this));s.login();}else minecraft.setScreen(new AccountScreen(this));
        }).bounds(buttonX,buttonY,220,20).build());
        addRenderableWidget(Button.builder(Component.literal("Открыть сайт Librium"),b->openSite(s.site+"/speedruns/start")).bounds(buttonX,buttonY+24,220,20).build());
        taskButton=addRenderableWidget(Button.builder(Component.literal("Начать забег"),b->openRun(this)).bounds(buttonX,buttonY+48,220,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b->onClose()).bounds(buttonX,buttonY+72,220,20).build());
        updateAccount();
    }
    private void updateAccount(){if(account!=null){account.setMessage(Component.literal(s.nickname.isEmpty()?"Привязать аккаунт":s.nickname));account.active=!s.busy;}}
    @Override public void tick(){super.tick();updateAccount();}
    public static void openRun(Screen parent){LibriumService s=LibriumService.INSTANCE;if(s.busy){s.message="Дождитесь завершения запроса";return;}s.fetch();Minecraft.getInstance().setScreen(new RunScreen(parent));}
    public static void connect(Screen parent){LibriumService s=LibriumService.INSTANCE;if(s.runId.isEmpty()||s.address.isEmpty()){s.message="Сначала загрузите задание";return;}s.startFailed=false;s.startPending=false;s.connecting=true;Minecraft mc=Minecraft.getInstance();ServerData data=new ServerData("Librium Speedruns",s.address,ServerData.Type.OTHER);ConnectScreen.startConnecting(parent,mc,ServerAddress.parseString(s.address),data,false,null);}
    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        super.render(g,mx,my,delta);
        g.drawCenteredString(font,title,width/2,Math.max(8,buttonY-42),0xffffffff);
        g.drawCenteredString(font,s.nickname.isEmpty()?"Аккаунт не привязан":"Подключённый аккаунт",width/2,Math.max(20,buttonY-27),0xffdddddd);
        if(s.nickname.isEmpty())drawIcon(g,account,Items.TRIPWIRE_HOOK);
        else PlayerFaceRenderer.draw(g,playerSkin.get(),iconX(account),account.getY()+2,16);
        drawIcon(g,taskButton,Items.BLAZE_POWDER);
        if(!s.runId.isEmpty())g.drawCenteredString(font,s.address+" • "+s.targetName,width/2,buttonY+122,0xffffdd66);
        g.drawCenteredString(font,Component.literal(s.message),width/2,height-16,0xffdddddd);
    }
    private int iconX(Button button){return Math.max(button.getX()+3,button.getX()+button.getWidth()/2-font.width(button.getMessage())/2-20);}
    private void drawIcon(GuiGraphics g,Button button,net.minecraft.world.item.Item item){g.renderItem(new ItemStack(item),iconX(button),button.getY()+2);}
    static void openSite(String url){try {net.minecraft.util.Util.getPlatform().openUri(URI.create(url));} catch(Exception e){LibriumService.INSTANCE.message="Не удалось открыть браузер";}}
    @Override public void onClose(){minecraft.setScreen(parent);}
}

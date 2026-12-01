package com.libriumteam.speedruns_mod.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import java.net.URI;

public class LibriumScreen extends Screen {
    private final Screen parent; private final LibriumService s=LibriumService.INSTANCE;
    public LibriumScreen(Screen parent){super(Component.literal("Librium Speedruns"));this.parent=parent;}
    @Override protected void init(){int x=width/2-100,y=height/2-55;
        addRenderableWidget(Button.builder(Component.literal("Авторизация / выйти"),b->{if(s.nickname.isEmpty())s.login();else s.logout();}).bounds(x,y,200,20).build());
        addRenderableWidget(Button.builder(Component.literal("Открыть сайт Librium"),b->openSite(s.site+"/speedruns/start")).bounds(x,y+24,200,20).build());
        addRenderableWidget(Button.builder(Component.literal("Проверить задание"),b->s.fetch()).bounds(x,y+48,200,20).build());
        addRenderableWidget(Button.builder(Component.literal("Подключиться к серверу"),b->connect(this)).bounds(x,y+72,200,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b->onClose()).bounds(x,y+96,200,20).build()); }
    public static void connect(Screen parent){LibriumService s=LibriumService.INSTANCE;if(s.runId.isEmpty()||s.address.isEmpty()){s.message="Сначала загрузите задание";return;}s.connecting=true;Minecraft mc=Minecraft.getInstance();ServerData data=new ServerData("Librium Speedruns",s.address,ServerData.Type.OTHER);ConnectScreen.startConnecting(parent,mc,ServerAddress.parseString(s.address),data,false,null);}
    @Override public void render(GuiGraphics g,int mx,int my,float delta){super.render(g,mx,my,delta);g.drawCenteredString(font,title,width/2,20,0xffffff);g.drawCenteredString(font,s.nickname.isEmpty()?"Не авторизован":"Librium: "+s.nickname,width/2,35,0xffffff);if(!s.code.isEmpty())g.drawCenteredString(font,"Код: "+s.code,width/2,48,0xffdd66);int y=height/2+68;if(!s.runId.isEmpty()){g.drawCenteredString(font,s.address+" • "+s.targetName,width/2,y,0xffffff);g.drawCenteredString(font,"Версия каталога: "+s.version,width/2,y+12,0xffdd66);}g.drawCenteredString(font,s.message,width/2,height-20,0xdddddd);}
    private static void openSite(String url){try {java.awt.Desktop.getDesktop().browse(URI.create(url));} catch(Exception e){LibriumService.INSTANCE.message="Не удалось открыть браузер";}}
    @Override public void onClose(){minecraft.setScreen(parent);}
}


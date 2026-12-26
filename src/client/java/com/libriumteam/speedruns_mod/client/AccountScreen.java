package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.CompatScreen;
import com.libriumteam.speedruns_mod.client.compat.UiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class AccountScreen extends CompatScreen {
    private final Screen parent;
    private final LibriumService service=LibriumService.INSTANCE;
    public AccountScreen(Screen parent){super(Component.literal("Аккаунт Librium"));this.parent=parent;}
    @Override protected void init(){
        int x=width/2-100,y=height/2;
        addRenderableWidget(Button.builder(Component.literal("Отвязать аккаунт"),b->{service.logout();ClientCompat.setScreen(minecraft,parent);}).bounds(x,y,200,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b->onClose()).bounds(x,y+24,200,20).build());
    }
    @Override protected void renderScreen(UiGraphics g,int mx,int my,float delta){g.centeredText(font,title,width/2,height/2-40,0xffffffff);g.centeredText(font,service.nickname,width/2,height/2-24,0xffdddddd);}
    @Override public void onClose(){ClientCompat.setScreen(minecraft,parent);}
}

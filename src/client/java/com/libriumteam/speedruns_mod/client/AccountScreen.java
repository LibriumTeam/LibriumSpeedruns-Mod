package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.CompatScreen;
import com.libriumteam.speedruns_mod.client.compat.CompatText;
import com.libriumteam.speedruns_mod.client.compat.UiGraphics;
import com.libriumteam.speedruns_mod.client.compat.WidgetCompat;
import net.minecraft.client.gui.screens.Screen;

public class AccountScreen extends CompatScreen {
    private final Screen parent;
    private final LibriumService service=LibriumService.INSTANCE;
    public AccountScreen(Screen parent){super(CompatText.literal("Аккаунт Librium"));this.parent=parent;}
    @Override protected void init(){
        int x=width/2-100,y=height/2;
        addRenderableWidget(WidgetCompat.button(CompatText.literal("Отвязать аккаунт"),b->{service.logout();ClientCompat.setScreen(minecraft,parent);},x,y,200,20));
        addRenderableWidget(WidgetCompat.button(CompatText.translatable("gui.back"),b->onClose(),x,y+24,200,20));
    }
    @Override protected void renderScreen(UiGraphics g,int mx,int my,float delta){g.centeredText(font,title,width/2,height/2-40,0xffffffff);g.centeredText(font,service.nickname,width/2,height/2-24,0xffdddddd);}
    @Override public void onClose(){ClientCompat.setScreen(minecraft,parent);}
}

package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.CompatId;
import com.libriumteam.speedruns_mod.client.compat.CompatScreen;
import com.libriumteam.speedruns_mod.client.compat.UiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The one-time user code is displayed locally and must be confirmed on the website. */
public class LinkAccountScreen extends CompatScreen {
    private final Screen parent;
    private final LibriumService s=LibriumService.INSTANCE;
    private Button open, copy, retry, confirmed;
    private int x,y;
    public LinkAccountScreen(Screen parent){super(Component.literal("Привязка аккаунта"));this.parent=parent;}
    @Override protected void init(){
        x=width/2-110;y=Math.min(height/2,height-134);
        open=addRenderableWidget(Button.builder(Component.literal("Открыть страницу привязки"),b->s.openVerificationPage()).bounds(x,y,220,20).build());
        copy=addRenderableWidget(Button.builder(Component.literal("Скопировать код"),b->{minecraft.keyboardHandler.setClipboard(s.code());s.message="Код скопирован";}).bounds(x,y+24,220,20).build());
        retry=addRenderableWidget(Button.builder(Component.literal("Получить новый код"),b->s.login()).bounds(x,y+48,220,20).build());
        confirmed=addRenderableWidget(Button.builder(Component.literal("Проверить подтверждение"),b->{
            if (!s.nickname.isEmpty()) ClientCompat.setScreen(minecraft,parent);
            else if (s.hasStoredSession()) s.restoreAccount();
            else s.pollNow();
        }).bounds(x,y+72,220,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b->onClose()).bounds(x,y+96,220,20).build());
        updateButtons();
    }
    private void updateButtons(){
        if (open == null) return;
        boolean linked = s.hasStoredSession();
        open.active = !linked && !s.code().isEmpty();
        copy.active = open.active;
        retry.active = !s.busy && !linked;
        confirmed.active = !s.busy && (linked || !s.code().isEmpty());
        confirmed.setMessage(Component.literal(!s.nickname.isEmpty() ? "Готово" : linked ? "Проверить аккаунт" : "Проверить подтверждение"));
    }
    @Override public void tick(){super.tick();updateButtons();}
    @Override protected void renderScreen(UiGraphics g,int mx,int my,float delta){
        g.centeredText(font,title,width/2,Math.max(8,y-76),0xffffffff);
        if(!s.hasStoredSession()){
            g.centeredText(font,"Перейдите на сайт и привяжите аккаунт",width/2,y-58,0xffeeeeee);
            g.centeredText(font,"Введите одноразовый код и подтвердите его:",width/2,y-45,0xffcccccc);
            g.centeredText(font,s.code().isEmpty()?(s.busy?"Получаем код...":"Код не получен"):s.code(),width/2,y-27,0xffffdd66);
            g.centeredText(font,s.site+"/speedruns/connect",width/2,y-14,0xffaaaaaa);
        }else if(!s.nickname.isEmpty()){
            g.centeredText(font,"Аккаунт привязан: "+s.nickname,width/2,y-45,0xff88ff88);
            g.centeredText(font,"Вернитесь в меню Librium",width/2,y-27,0xffeeeeee);
        }
        drawIcon(g,open,MenuIcons.COMPASS);
        drawIcon(g,copy,MenuIcons.PAPER);
        drawIcon(g,retry,MenuIcons.TRIPWIRE_HOOK);
        drawIcon(g,confirmed,MenuIcons.LIME_DYE);
        g.centeredText(font,Component.literal(s.message),width/2,height-15,0xffdddddd);
    }
    private void drawIcon(UiGraphics g,Button button,CompatId texture){int left=Math.max(button.getX()+3,button.getX()+button.getWidth()/2-font.width(button.getMessage())/2-20);MenuIcons.draw(g,texture,left,button.getY()+2);}
    @Override public void onClose(){if(!s.hasStoredSession())s.cancelLogin();ClientCompat.setScreen(minecraft,parent);}
}

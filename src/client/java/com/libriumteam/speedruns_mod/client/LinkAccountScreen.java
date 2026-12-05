package com.libriumteam.speedruns_mod.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** The one-time user code is displayed locally and must be confirmed on the website. */
public class LinkAccountScreen extends Screen {
    private final Screen parent;
    private final LibriumService s=LibriumService.INSTANCE;
    private Button open, copy, retry, confirmed;
    private int x,y;
    public LinkAccountScreen(Screen parent){super(Component.literal("Привязка аккаунта"));this.parent=parent;}
    @Override protected void init(){
        x=width/2-110;y=Math.min(height/2,height-134);
        open=addRenderableWidget(Button.builder(Component.literal("Открыть страницу привязки"),b->s.openVerificationPage()).bounds(x,y,220,20).build());
        copy=addRenderableWidget(Button.builder(Component.literal("Скопировать код"),b->{minecraft.keyboardHandler.setClipboard(s.code);s.message="Код скопирован";}).bounds(x,y+24,220,20).build());
        retry=addRenderableWidget(Button.builder(Component.literal("Получить новый код"),b->s.login()).bounds(x,y+48,220,20).build());
        confirmed=addRenderableWidget(Button.builder(Component.literal("Я подтвердил"),b->{s.message="Проверяем подтверждение на сайте...";s.pollNow();minecraft.setScreen(parent);}).bounds(x,y+72,220,20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b->onClose()).bounds(x,y+96,220,20).build());
        updateButtons();
    }
    private void updateButtons(){if(open==null)return;open.active=!s.code.isEmpty();copy.active=!s.code.isEmpty();retry.active=!s.busy&&s.nickname.isEmpty();confirmed.active=!s.code.isEmpty()||!s.nickname.isEmpty();}
    @Override public void tick(){super.tick();updateButtons();}
    @Override public void render(GuiGraphics g,int mx,int my,float delta){
        super.render(g,mx,my,delta);
        g.drawCenteredString(font,title,width/2,Math.max(8,y-76),0xffffffff);
        if(s.nickname.isEmpty()){
            g.drawCenteredString(font,"Перейдите на сайт и привяжите аккаунт",width/2,y-58,0xffeeeeee);
            g.drawCenteredString(font,"Введите одноразовый код и подтвердите его:",width/2,y-45,0xffcccccc);
            g.drawCenteredString(font,s.code.isEmpty()?(s.busy?"Получаем код...":"Код не получен"):s.code,width/2,y-27,0xffffdd66);
            g.drawCenteredString(font,s.site+"/speedruns/connect",width/2,y-14,0xffaaaaaa);
        }else{
            g.drawCenteredString(font,"Аккаунт привязан: "+s.nickname,width/2,y-45,0xff88ff88);
            g.drawCenteredString(font,"Вернитесь в меню Librium",width/2,y-27,0xffeeeeee);
        }
        drawIcon(g,open,Items.COMPASS);
        drawIcon(g,copy,Items.PAPER);
        drawIcon(g,retry,Items.TRIPWIRE_HOOK);
        drawIcon(g,confirmed,Items.LIME_DYE);
        g.drawCenteredString(font,Component.literal(s.message),width/2,height-15,0xffdddddd);
    }
    private void drawIcon(GuiGraphics g,Button button,net.minecraft.world.item.Item item){int left=Math.max(button.getX()+3,button.getX()+button.getWidth()/2-font.width(button.getMessage())/2-20);g.renderItem(new ItemStack(item),left,button.getY()+2);}
    @Override public void onClose(){if(s.nickname.isEmpty())s.cancelLogin();minecraft.setScreen(parent);}
}

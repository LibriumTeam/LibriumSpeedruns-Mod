package com.libriumteam.speedruns_mod.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;

public class LibriumSpeedrunsModClient implements ClientModInitializer {
    private long heartbeat;
    @Override public void onInitializeClient() {
        LibriumService s=LibriumService.INSTANCE;
        ScreenEvents.AFTER_INIT.register((client,screen,w,h)->{if(screen instanceof TitleScreen)Screens.getButtons(screen).add(Button.builder(Component.literal("Librium Speedruns"),b->client.setScreen(new LibriumScreen(screen))).bounds(w/2+104,h/4+48,145,20).build());else if(screen instanceof JoinMultiplayerScreen)Screens.getButtons(screen).add(Button.builder(Component.literal("Librium: подключиться"),b->LibriumScreen.connect(screen)).bounds(w/2-100,8,200,20).build());});
        ClientTickEvents.END_CLIENT_TICK.register(client->{
            s.poll();
            if(s.connecting&&!s.running&&!s.busy&&client.player!=null&&client.level!=null&&client.getCurrentServer()!=null&&client.getCurrentServer().ip.equalsIgnoreCase(s.address)){
                s.initialTargetCount=countTarget(client,s.targetId); s.connecting=false; s.event("start");
            }
            if(s.running){
                if(client.player==null||client.level==null){s.event("disconnect");return;}
                if(!s.busy){
                    int count=countTarget(client,s.targetId);
                    if(count>s.initialTargetCount){s.event("finish");return;}
                    s.initialTargetCount=count;
                    if(System.currentTimeMillis()-heartbeat>30000){heartbeat=System.currentTimeMillis();s.event("heartbeat");}
                }
            }
        });
        HudRenderCallback.EVENT.register((graphics,tickCounter)->{if(s.running){long seconds=((s.stoppedNanos==0?System.nanoTime():s.stoppedNanos)-s.startNanos)/1_000_000_000L;graphics.drawString(net.minecraft.client.Minecraft.getInstance().font,String.format("Librium  %02d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60),8,8,0xffffff,true);graphics.drawString(net.minecraft.client.Minecraft.getInstance().font,s.targetName,8,20,0xffdd66,true);}});
    }
    private static int countTarget(net.minecraft.client.Minecraft client,String target){int count=0;for(var stack:client.player.getInventory().getNonEquipmentItems())if(!stack.isEmpty()&&BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(target))count+=stack.getCount();return count;}
}

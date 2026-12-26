package com.libriumteam.speedruns_mod.client;

import net.fabricmc.api.ClientModInitializer;
import com.libriumteam.speedruns_mod.ConnectionTransitionPolicy;
import com.libriumteam.speedruns_mod.RunStateOwner;
import com.libriumteam.speedruns_mod.TargetIdentity;
import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.ClientEventsCompat;
import com.libriumteam.speedruns_mod.client.compat.UiGraphics;
import com.libriumteam.speedruns_mod.client.compat.WidgetCompat;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;

public class LibriumSpeedrunsModClient implements ClientModInitializer {
    private long heartbeat;
    private boolean deathObserved;
    private boolean restartAfterRespawn;
    private final ConnectionTransitionPolicy connectionPolicy=new ConnectionTransitionPolicy();
    @Override public void onInitializeClient() {
        LibriumService s=LibriumService.INSTANCE;
        LibriumRealtime.INSTANCE.start();
        ClientEventsCompat.onScreenInit((client,screen,w,h)->{
            if(screen instanceof TitleScreen){
                var buttons=ClientCompat.screenWidgets(screen);
                var multiplayer=buttons.stream().filter(button->button.getMessage().getString().equals(Component.translatable("menu.multiplayer").getString())).findFirst().orElse(null);
                if(multiplayer!=null){
                    int after=multiplayer.getY();
                    for(var button:buttons)if(button.getY()>after)button.setY(button.getY()+24);
                    int bottom=buttons.stream().mapToInt(button->button.getY()+button.getHeight()).max().orElse(0);
                    int offset=Math.max(0,bottom-(h-4));
                    if(offset>0)for(var button:buttons)button.setY(button.getY()-offset);
                    Button speedruns = Button.builder(Component.literal("Librium Speedruns"),
                            b -> ClientCompat.setScreen(client, new LibriumScreen(screen)))
                            .bounds(multiplayer.getX(), multiplayer.getY()+24, multiplayer.getWidth(), 20).build();
                    buttons.add(speedruns);

                    ClientEventsCompat.onAfterExtract(screen, (ignored, graphics, mouseX, mouseY, delta) -> {
                        if (WidgetCompat.isVisible(speedruns) && speedruns.getWidth() >= client.font.width(speedruns.getMessage()) + 44)
                            MenuIcons.draw(graphics, MenuIcons.BLAZE_POWDER, speedruns.getX()+5, speedruns.getY()+2);
                        if (LibriumRealtime.INSTANCE.hasUnread() && WidgetCompat.isVisible(speedruns)) {
                            int dotX = speedruns.getX() + speedruns.getWidth() - 10;
                            int dotY = speedruns.getY() + 7;
                            graphics.fill(dotX - 1, dotY - 1, dotX + 4, dotY + 4, 0xff171717);
                            graphics.fill(dotX, dotY, dotX + 3, dotY + 3, 0xffffcc33);
                        }
                    });
                }
            }else if(screen instanceof JoinMultiplayerScreen)ClientCompat.screenWidgets(screen).add(Button.builder(Component.literal("Librium Speedruns"),b->LibriumScreen.openRun(screen)).bounds(w/2-100,8,200,20).build());
            if(screen instanceof DeathScreen && client.level!=null&&!client.level.getLevelData().isHardcore() && (s.runSnapshot().locallyActive()||s.resetPending()||!s.resetNotice.isEmpty())){
                int firstY=ClientCompat.screenWidgets(screen).stream().mapToInt(button->button.getY()).min().orElse(h/4+72);
                int nextY=ClientCompat.screenWidgets(screen).stream().mapToInt(button->button.getY()+button.getHeight()).max().orElse(h/4+120)+4;
                Button restart=Button.builder(Component.literal("Возродиться и начать заново"),b->{
                    if(s.runSnapshot().locallyActive()){s.reset("death");}
                    else if(client.player!=null){restartAfterRespawn=true;client.player.respawn();ClientCompat.setScreen(client,null);}
                }).bounds(w/2-100,Math.min(h-24,nextY),200,20).build();
                restart.active=false;
                ClientCompat.screenWidgets(screen).add(restart);
                int[] deathScreenTicks={0};
                ScreenEvents.afterTick(screen).register(ignored->{
                    RunStateOwner.Snapshot run=s.runSnapshot();
                    restart.setMessage(Component.literal(run.resetPending()?"Сбрасываем попытку...":run.locallyActive()?"Повторить сброс попытки":"Возродиться и начать заново"));
                    restart.active=++deathScreenTicks[0]>=20&&!s.busy&&!run.resetPending()&&run.hasRun()&&(run.locallyActive()||run.status().equals("issued"));
                });
                ClientEventsCompat.onAfterExtract(screen,(ignored,graphics,mouseX,mouseY,delta)->{
                    RunStateOwner.Snapshot run=s.runSnapshot();
                    String notice=run.resetPending()?"Сбрасываем попытку...":run.locallyActive()?(s.resetNotice.isEmpty()?"Попытка будет сброшена":"Не удалось сбросить попытку"):run.status().equals("issued")?"Попытка сброшена. Время обнулено.":s.resetNotice;
                    graphics.centeredText(client.font,notice,w/2,Math.max(4,firstY-14),0xffffffff);
                });
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client->{
            LibriumRealtime.INSTANCE.tick(client);
            s.poll();
            if (s.connecting && client.player == null && (ClientCompat.screen(client) instanceof DisconnectedScreen || ClientCompat.screen(client) instanceof RunScreen)) {
                s.connecting = false;
                s.message = "Подключение не завершилось. Можно повторить попытку.";
            }
            if(s.connecting&&!s.runSnapshot().locallyActive()&&!s.busy&&client.player!=null&&client.level!=null){
                RunStateOwner.Snapshot run=s.runSnapshot();
                var actual=client.getCurrentServer();
                var expected=net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(run.address());
                var joined=actual==null?null:net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(actual.ip);
                s.connecting=false;
                if(joined!=null&&expected.getHost().equalsIgnoreCase(joined.getHost())&&expected.getPort()==joined.getPort()){
                    s.beginTargetTracking(countTarget(client,run));s.event("start");
                }else{s.startFailed=true;s.message="Не удалось проверить адрес сервера";}
            }
            RunStateOwner.Snapshot tickRun=s.runSnapshot();
            if(restartAfterRespawn&&client.player!=null&&client.level!=null&&client.player.isAlive()&&!(ClientCompat.screen(client) instanceof DeathScreen)&&!s.busy&&!tickRun.resetPending()){
                restartAfterRespawn=false;
                if(tickRun.status().equals("issued")&&tickRun.hasRun()){s.beginTargetTracking(countTarget(client,tickRun));s.event("start");}
            }
            if(s.startFailed&&client.player==null&&!s.connecting)s.startFailed=false;
            if(client.player==null&&!tickRun.locallyActive()&&!tickRun.resetPending()&&!s.connecting)s.resetNotice="";
            if(tickRun.locallyActive()){
                if(client.player!=null&&client.player.isDeadOrDying()){if(!deathObserved&&!s.busy){deathObserved=true;s.reset("death");}return;}
                if(client.player!=null&&!client.player.isDeadOrDying())deathObserved=false;
                if(client.player==null||client.level==null){
                    boolean menu=ClientCompat.screen(client) instanceof TitleScreen||ClientCompat.screen(client) instanceof JoinMultiplayerScreen;
                    if(connectionPolicy.shouldPause(false,menu,ClientCompat.screen(client) instanceof DisconnectedScreen,System.currentTimeMillis())){restartAfterRespawn=false;s.event("disconnect");return;}
                    // A proxy or dimension transfer can temporarily clear the world.
                    if(!s.busy&&System.currentTimeMillis()-heartbeat>30000){heartbeat=System.currentTimeMillis();s.event("heartbeat");}
                    return;
                }
                connectionPolicy.shouldPause(true,false,false,System.currentTimeMillis());
                // Inventory observations never wait for the network lock: a target gained while a
                // heartbeat/start is in flight is latched and its finish is queued by the service.
                int count=countTarget(client,tickRun);
                var observation=s.observeTarget(count);
                if(observation.finishRequested()){
                    var connection = client.getConnection();
                    Component item = TargetItem.name(tickRun.targetId(), tickRun.targetName(), tickRun.version());
                    s.finish(seconds -> client.execute(() -> {
                        if(client.player != null && client.getConnection() == connection)
                            showFinish(client, item, seconds);
                    }));
                    return;
                }
                if(!s.busy&&System.currentTimeMillis()-heartbeat>30000){heartbeat=System.currentTimeMillis();s.event("heartbeat");}
            }
        });
        ClientEventsCompat.addHudBefore(VanillaHudElements.CHAT,Identifier.fromNamespaceAndPath("speedruns-mod","run"),graphics->{
            LibriumRealtime.INSTANCE.renderHud(graphics,net.minecraft.client.Minecraft.getInstance().font);
            RunStateOwner.Snapshot run=s.runSnapshot();
            if(!(run.locallyActive()||run.startPending()||s.startFailed||!s.resetNotice.isEmpty()))return;
            var client=net.minecraft.client.Minecraft.getInstance();if(client.player==null||client.level==null)return;
            if(!s.resetNotice.isEmpty()){
                int textWidth=Math.max(80,Math.min(260,graphics.guiWidth()-24));
                var lines=client.font.split(Component.literal(s.resetNotice),textWidth);
                graphics.fill(6,6,textWidth+18,24+Math.min(lines.size(),3)*10,0xb0000000);
                graphics.text(client.font,"Librium Speedruns",10,9,0xffffffff,true);
                for(int i=0;i<Math.min(lines.size(),3);i++)graphics.text(client.font,lines.get(i),10,22+i*10,0xffffdd66,true);
                return;
            }
            graphics.fill(6,6,Math.max(190,client.font.width("Librium Speedruns  00:00:00")+20),43,0xb0000000);
            String line;
            if(s.startFailed)line="Не удалось начать забег";
            else if(run.startPending())line="Подтверждаем запуск...";
            else {line="Librium Speedruns  "+com.libriumteam.speedruns_mod.RunTimer.format(s.elapsedNowMilliseconds());}
            graphics.text(client.font,line,10,9,s.startFailed?0xffff7777:0xffffffff,true);
            var item=TargetItem.resolve(run.targetId(),run.version());
            graphics.item(new ItemStack(item==Items.AIR?Items.BARRIER:item),10,23);
            // Keep the HTTP status code inside the existing HUD width by dropping only the redundant transport phrase.
            String detail=s.startFailed?s.message.replace("Сервер ответил: ",""):TargetItem.name(run.targetId(),run.targetName(),run.version()).getString();
            graphics.text(client.font,client.font.plainSubstrByWidth(detail,155),30,27,s.startFailed?0xffffaaaa:0xffffdd66,true);
        });
    }

    private static void showFinish(Minecraft client, Component item, long seconds) {
        String time = String.format("%02d:%02d:%02d", seconds/3600, seconds/60%60, seconds%60);
        ClientCompat.resetTitleTimes(client);
        ClientCompat.setSubtitle(client, Component.literal(client.font.plainSubstrByWidth(
                item.getString(), (client.getWindow().getGuiScaledWidth()-16)/2)));
        String title = client.font.width("Предмет получен!") * 4 <= client.getWindow().getGuiScaledWidth()-16
                ? "Предмет получен!" : "Получено!";
        ClientCompat.setTitle(client, Component.literal(title).withStyle(ChatFormatting.GOLD));
        ClientCompat.sendSystemMessage(client, Component.literal("Забег завершён за " + time + " — ")
                .withStyle(ChatFormatting.GREEN).append(item.copy().withStyle(ChatFormatting.GOLD)));
        UiSound.play(client.getSoundManager(), SoundEvents.PLAYER_LEVELUP, 1.0F);
    }

    private static int countTarget(net.minecraft.client.Minecraft client,RunStateOwner.Snapshot run){String clientId=TargetIdentity.clientItemId(run.targetId(),run.version());if(!TargetIdentity.isUsableInventoryTarget(clientId))return 0;var expected=TargetItem.resolve(run.targetId(),run.version());if(expected==Items.AIR)return 0;int count=0;for(var stack:client.player.getInventory().getNonEquipmentItems())if(!stack.isEmpty()&&stack.getItem()==expected)count+=stack.getCount();return count;}
}

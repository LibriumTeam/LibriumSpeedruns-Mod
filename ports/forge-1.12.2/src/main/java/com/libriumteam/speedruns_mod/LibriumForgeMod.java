package com.libriumteam.speedruns_mod;

import com.libriumteam.speedruns_mod.client.LibriumRealtime;
import com.libriumteam.speedruns_mod.client.forge.ForgeClientPlatform;
import com.libriumteam.speedruns_mod.client.forge.ForgeGameplayAdapter;
import com.libriumteam.speedruns_mod.client.forge.ForgeLibriumScreen;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiGameOver;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Keyboard;

/** Client-only Forge 1.12.2 production entrypoint. */
@Mod(modid = LibriumForgeMod.MOD_ID, name = "Librium Speedruns", version = LibriumVersion.VERSION,
        acceptedMinecraftVersions = "[1.12.2]", clientSideOnly = true,
        guiFactory = "com.libriumteam.speedruns_mod.client.forge.ForgeConfigGuiFactory")
public final class LibriumForgeMod {
    public static final String MOD_ID = "speedruns-mod";
    private static final int MAIN_MENU_ENTRY = 9801;
    private static final int MULTIPLAYER_ENTRY = 9802;

    private static Logger logger;
    private static volatile boolean clientInitialized;
    private final ForgeGameplayAdapter gameplay = new ForgeGameplayAdapter();
    private final KeyBinding openRunKey = new KeyBinding("key.speedruns-mod.open_run", KeyConflictContext.UNIVERSAL,
            Keyboard.KEY_J, "key.categories.misc");

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        logger = event.getModLog();
        LibriumPlatform.install(new ForgeClientPlatform(event.getModConfigurationDirectory().toPath()));
        ClientRegistry.registerKeyBinding(openRunKey);
        MinecraftForge.EVENT_BUS.register(this);
        logger.info("Librium Speedruns {} preInit: minecraft={} forge={} java={} vendor={} side={} gameDir={}",
                LibriumVersion.VERSION, Loader.MC_VERSION, ForgeVersion.getVersion(),
                System.getProperty("java.version"), System.getProperty("java.vendor"),
                event.getSide(), Minecraft.getMinecraft() == null ? "unset" : Minecraft.getMinecraft().mcDataDir.getAbsolutePath());
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        clientInitialized = true;
        LibriumRealtime.INSTANCE.start();
        if (logger != null) {
            logger.info("Librium Speedruns {} init complete: side={} java={} forge={} minecraft={}",
                    LibriumVersion.VERSION, event.getSide(), System.getProperty("java.version"),
                    ForgeVersion.getVersion(), Loader.MC_VERSION);
        }
    }

    public static boolean clientInitialized() {
        return clientInitialized;
    }

    @SubscribeEvent
    public void onInitGui(GuiScreenEvent.InitGuiEvent.Post event) {
        if (event.getGui() instanceof GuiMainMenu) {
            List<GuiButton> buttons = event.getButtonList();
            GuiButton multiplayer = findButton(buttons, 2, I18n.format("menu.multiplayer"));
            if (multiplayer == null) return;
            for (GuiButton button : buttons) {
                if (button != multiplayer && button.y > multiplayer.y) button.y += 24;
            }
            int bottom = 0;
            for (GuiButton button : buttons) bottom = Math.max(bottom, button.y + button.height);
            int offset = Math.max(0, bottom - (event.getGui().height - 4));
            if (offset > 0) for (GuiButton button : buttons) button.y -= offset;
            GuiButton entry = new GuiButton(MAIN_MENU_ENTRY, multiplayer.x, multiplayer.y + 24, multiplayer.width,
                    multiplayer.height, "Librium Speedruns");
            buttons.add(entry);
        } else if (event.getGui() instanceof GuiMultiplayer) {
            event.getButtonList().add(new GuiButton(MULTIPLAYER_ENTRY, event.getGui().width / 2 - 100, 8, 200, 20,
                    "Librium Speedruns"));
        } else if (event.getGui() instanceof GuiGameOver) {
            gameplay.onDeathScreenInit(event.getGui(), event.getButtonList());
        }
    }

    private static GuiButton findButton(List<GuiButton> buttons, int id, String label) {
        for (GuiButton button : buttons) {
            if (button.id == id) return button;
        }
        for (GuiButton button : buttons) {
            if (label != null && label.equals(button.displayString)) return button;
        }
        return null;
    }

    @SubscribeEvent
    public void onActionPerformed(GuiScreenEvent.ActionPerformedEvent.Post event) {
        if (event.getButton().id == MAIN_MENU_ENTRY && event.getGui() instanceof GuiMainMenu) {
            Minecraft.getMinecraft().displayGuiScreen(new ForgeLibriumScreen(event.getGui()));
        } else if (event.getButton().id == MULTIPLAYER_ENTRY && event.getGui() instanceof GuiMultiplayer) {
            ForgeLibriumScreen.openRun(event.getGui());
        } else if (event.getButton().id == ForgeGameplayAdapter.DEATH_RESTART_BUTTON
                && event.getGui() instanceof GuiGameOver) {
            gameplay.onDeathRestart(Minecraft.getMinecraft());
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.type != TickEvent.Type.CLIENT) return;
        if (openRunKey.isPressed()) LibriumRealtime.INSTANCE.onOpenRunKey();
        LibriumRealtime.INSTANCE.tick();
        gameplay.tick();
    }

    @SubscribeEvent
    public void onRenderOverlay(RenderGameOverlayEvent.Post event) {
        gameplay.onRenderOverlay(event);
    }
}

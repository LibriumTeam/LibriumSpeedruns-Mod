package com.libriumteam.speedruns_mod.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

public final class LibriumModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<LibriumScreen> getModConfigScreenFactory() {
        return LibriumScreen::new;
    }
}

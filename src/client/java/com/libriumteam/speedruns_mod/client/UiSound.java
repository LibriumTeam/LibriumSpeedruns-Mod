package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;

/** Plays the same UI cue through a version-specific sound constructor. */
final class UiSound {
    private UiSound() { }

    static void play(SoundManager manager, SoundEvent sound, float pitch) {
        ClientCompat.playUiSound(manager, sound, pitch);
    }
}

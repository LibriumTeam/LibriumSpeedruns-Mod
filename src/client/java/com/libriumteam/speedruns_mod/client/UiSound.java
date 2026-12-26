package com.libriumteam.speedruns_mod.client;

import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/** Plays the same UI cue through the shared sound constructor across supported Minecraft versions. */
final class UiSound {
    private UiSound() { }

    static void play(SoundManager manager, SoundEvent sound, float pitch) {
        manager.play(new SimpleSoundInstance(sound.location(), SoundSource.UI, 0.25F, pitch,
                SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE, 0.0, 0.0, 0.0, true));
    }
}

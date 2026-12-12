package com.avrix.api.mixins.common;

import com.avrix.api.localization.PluginTranslations;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.core.Translator;

/**
 * Restores plugin UI messages and publishes the completed translation snapshot
 * after {@link Translator#loadFiles()} rebuilds the native tables.
 */
@Mixin(Translator.class)
abstract class TranslatorMixin {
    @Inject(method = "loadFiles()V", at = @At("RETURN"))
    private static void restorePluginTranslations(CallbackInfo callback) {
        PluginTranslations.onTranslationsLoaded();
    }
}

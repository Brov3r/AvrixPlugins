package com.avrix.api.mixins.client;

import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import zombie.characters.Faction;
import zombie.network.fields.FactionTag;
import zombie.network.packets.faction.FactionSyncPacket;

/**
 * Applies tag removal from {@link FactionSyncPacket} before the native Lua notification.
 */
@Mixin(value = FactionSyncPacket.class, remap = false)
public class FactionSyncPacketMixin {
    @Shadow
    @Final
    private FactionTag factionTag;

    private FactionSyncPacketMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    @Inject(
            method = "processClient(Lzombie/core/raknet/UdpConnection;)V",
            at = @At(value = "INVOKE", target = "Lzombie/Lua/LuaEventManager;"
                    + "triggerEvent(Ljava/lang/String;Ljava/lang/Object;)V"),
            require = 1,
            allow = 1
    )
    private void avrix$clearAbsentTag(CallbackInfo info, @Local(index = 2) Faction faction) {
        String tag = factionTag.getTag();
        if (tag == null || tag.isEmpty()) {
            faction.setTag(null);
        }
    }
}

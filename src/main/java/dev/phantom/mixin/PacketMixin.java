package dev.phantom.mixin;

import dev.phantom.Category;
import dev.phantom.Phantom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// TAIL injections only run on the main client thread.
@Mixin(ClientPacketListener.class)
public class PacketMixin {
    @Inject(method = "handleSoundEvent", at = @At("TAIL"))
    private void phantom$sound(ClientboundSoundPacket p, CallbackInfo ci) {
        String id = p.getSound().value().location().getPath();
        Phantom.detect(Category.of(id), id, new Vec3(p.getX(), p.getY(), p.getZ()));
    }

    @Inject(method = "handleSoundEntityEvent", at = @At("TAIL"))
    private void phantom$entitySound(ClientboundSoundEntityPacket p, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        var entity = mc.level.getEntity(p.getId());
        if (entity == null || entity == mc.player) return;
        String id = p.getSound().value().location().getPath();
        Phantom.detect(Category.of(id), id, entity.position());
    }

    @Inject(method = "handleLevelEvent", at = @At("TAIL"))
    private void phantom$levelEvent(ClientboundLevelEventPacket p, CallbackInfo ci) {
        Vec3 pos = Vec3.atCenterOf(p.getPos());
        if (p.getType() == 2001) {
            boolean crop = Block.stateById(p.getData()).getBlock() instanceof CropBlock;
            Phantom.detect(crop ? Category.FARM : Category.BREAK, "block_destroyed", pos);
        } else if (p.getType() == 1500 || p.getType() == 1505) {
            Phantom.detect(Category.FARM, "farm_event", pos);
        }
    }
}

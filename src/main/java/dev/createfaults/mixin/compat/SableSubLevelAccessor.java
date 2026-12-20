package dev.createfaults.mixin.compat;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.SubLevel", remap = false)
public interface SableSubLevelAccessor {
    @Invoker("isRemoved") boolean createFaults$isRemoved();
}

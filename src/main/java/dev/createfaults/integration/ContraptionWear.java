package dev.createfaults.integration;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.network.ContraptionWearPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Map;

/** Owned by one entity; no global entity cache survives unloads or dimension changes. */
public final class ContraptionWear {
    public interface Owner { ContraptionWear createFaults$wear(); }
    private final AbstractContraptionEntity entity;
    private final Map<BlockPos, FaultBehaviour> machines = new HashMap<>();
    private final java.util.Set<BlockPos> stoppedActors = new java.util.HashSet<>();
    private Object initializedContraption;
    private int syncTicks;
    private long lastWearTick = Long.MIN_VALUE;
    public ContraptionWear(AbstractContraptionEntity entity) { this.entity = entity; }
    public static ContraptionWear of(AbstractContraptionEntity entity) { return ((Owner) entity).createFaults$wear(); }
    public FaultBehaviour get(BlockPos pos) { initialize(); return machines.get(pos); }

    private void initialize() {
        var contraption = entity.getContraption();
        if (contraption == null || initializedContraption == contraption) return;
        initializedContraption = contraption;
        machines.clear();
        stoppedActors.clear();
        lastWearTick = Long.MIN_VALUE;
        for (var entry : new ArrayList<>(contraption.getBlocks().entrySet())) {
            var info = entry.getValue();
            if (!(info.state().getBlock() instanceof EntityBlock factory)) continue;
            if (!(factory.newBlockEntity(info.pos(), info.state()) instanceof SmartBlockEntity proxy)) continue;
            proxy.setLevel(entity.level());
            var fault = proxy.getBehaviour(FaultBehaviour.TYPE);
            if (fault == null) continue;
            if (info.nbt() != null) fault.read(info.nbt(), entity.registryAccess(), false);
            if (!fault.initializePortable()) continue;
            machines.put(info.pos(), fault);
            if (!entity.level().isClientSide) persist(info.pos(), fault);
        }
    }

    private void persist(BlockPos pos, FaultBehaviour fault) {
        var contraption = entity.getContraption();
        var info = contraption.getBlocks().get(pos);
        if (info == null || info.state().isAir()) return;
        CompoundTag nbt = info.nbt();
        if (nbt == null) {
            nbt = new CompoundTag();
            var replacement = new StructureBlockInfo(pos, info.state(), nbt);
            contraption.getBlocks().put(pos, replacement);
            for (var actor : contraption.getActors()) if (actor.left.pos().equals(pos)) {
                actor.left = replacement;
                actor.right.blockEntityData = nbt;
            }
        }
        fault.write(nbt, entity.registryAccess(), false);
        var updates = ((dev.createfaults.mixin.ContraptionAccessor) contraption).createFaults$updateTags();
        fault.write(updates.computeIfAbsent(pos, p -> new CompoundTag()), entity.registryAccess(), true);
    }

    /** Flush without aging: saving or disassembling can happen between two entity ticks. */
    public void flush() {
        if (entity.level().isClientSide) return;
        initialize();
        for (var entry : machines.entrySet()) persist(entry.getKey(), entry.getValue());
    }

    public void tick() {
        initialize();
        if (entity.getContraption() == null) return;
        machines.keySet().removeIf(pos -> entity.getContraption().getBlocks().get(pos) == null || entity.getContraption().getBlocks().get(pos).state().isAir());
        entity.getContraption().getActors().removeIf(actor -> entity.getContraption().getBlocks().get(actor.left.pos()).state().isAir());
        if (entity.level().isClientSide) return;
        long now = entity.level().getGameTime();
        if (lastWearTick == now) return;
        lastWearTick = now;
        Map<BlockPos, MovementContext> actors = new HashMap<>();
        for (var actor : entity.getContraption().getActors()) actors.put(actor.left.pos(), actor.right);
        boolean transition = false;
        for (var entry : machines.entrySet()) {
            var fault = entry.getValue();
            var context = actors.get(entry.getKey());
            var behaviour = context == null ? null : MovementBehaviour.REGISTRY.get(context.state);
            boolean working = behaviour != null && behaviour.isActive(context) && !context.disabled
                && (context.stall || context.motion.lengthSqr() > 1e-8);
            boolean jammed = fault.state().jammed();
            fault.tickPortable(working, 1);
            transition |= jammed != fault.state().jammed() || fault.state().destroyed();
            if (fault.efficiency() == 0 && context != null) {
                if (behaviour != null && stoppedActors.add(entry.getKey())) behaviour.stopMoving(context);
                if (context.stall && behaviour != null) behaviour.cancelStall(context);
                context.stall = false;
                context.firstMovement = true;
            } else if (context != null && behaviour != null && stoppedActors.remove(entry.getKey())) {
                behaviour.startMoving(context);
                context.firstMovement = true;
            }
            persist(entry.getKey(), fault);
        }
        if (++syncTicks >= 20 || transition) { syncTicks = 0; sync(); }
    }

    public boolean allow(MovementContext context) {
        var fault = get(context.localPos);
        if (fault == null) return true;
        boolean allowed = fault.allowWorkTick();
        if (!allowed) context.firstMovement = true;
        return allowed;
    }

    public boolean repair(Player player, BlockPos pos, InteractionHand hand) {
        var fault = get(pos);
        if (hand == null || fault == null || fault.state() == null || !fault.state().jammed() || player.isShiftKeyDown()
            || !player.mayBuild() || !player.getItemInHand(hand).is(CreateFaults.WRENCHES)) return false;
        Vec3 world = entity.toGlobalVector(Vec3.atCenterOf(pos), 1);
        if (player.getEyePosition().distanceToSqr(world) > 64 || !entity.level().mayInteract(player, BlockPos.containing(world))) return false;
        if (entity.level().isClientSide) return true;
        if (!fault.repairPortable()) return false;
        persist(pos, fault);
        sync();
        player.displayClientMessage(net.minecraft.network.chat.Component.translatable("create_faults.repaired"), true);
        return true;
    }

    public void finishTick() {
        if (entity.level().isClientSide || entity.getContraption() == null) return;
        var contraption = entity.getContraption();
        for (var entry : new ArrayList<>(machines.entrySet())) {
            if (!entry.getValue().state().destroyed()) continue;
            var pos = entry.getKey();
            contraption.getActors().removeIf(pair -> {
                if (!pair.left.pos().equals(pos)) return false;
                var behaviour = MovementBehaviour.REGISTRY.get(pair.right.state);
                if (behaviour != null) behaviour.stopMoving(pair.right);
                return true;
            });
            contraption.getInteractors().remove(pos);
            var removed = contraption.getBlocks().get(pos);
            // AIR stays in the palette so disassembly cannot resurrect the scrapped machine.
            entity.setBlock(pos, new StructureBlockInfo(pos, Blocks.AIR.defaultBlockState(), null));
            contraption.invalidateColliders();
            if (entity.level().getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)) {
                Vec3 at = entity.toGlobalVector(Vec3.atCenterOf(pos), 1);
                for (var stack : entry.getValue().scrapDrops()) entity.level().addFreshEntity(new ItemEntity(entity.level(), at.x, at.y, at.z, stack));
                if (removed != null && removed.state().getBlock() instanceof dev.createfaults.workstation.MaterialStationBlock
                    && !contraption.getStorage().getAllItemStorages().containsKey(pos))
                    dev.createfaults.workstation.MaterialStationEntity.dropPortableContents(entity.level(), at, removed.nbt());
            }
            machines.remove(pos);
            ((dev.createfaults.mixin.ContraptionAccessor) contraption).createFaults$updateTags().remove(pos);
        }
    }

    public void sync() {
        if (entity.level().isClientSide) return;
        for (var packet : packets()) PacketDistributor.sendToPlayersTrackingEntity(entity, packet);
    }
    public void syncTo(ServerPlayer player) { initialize(); for (var packet : packets()) PacketDistributor.sendToPlayer(player, packet); }
    private java.util.List<ContraptionWearPayload> packets() {
        var result = new ArrayList<ContraptionWearPayload>();
        CompoundTag batch = new CompoundTag();
        int count = 0;
        for (var entry : machines.entrySet()) {
            batch.put(Long.toString(entry.getKey().asLong()), entry.getValue().snapshot());
            if (++count == 64) { result.add(new ContraptionWearPayload(entity.getId(), batch)); batch = new CompoundTag(); count = 0; }
        }
        if (count != 0) result.add(new ContraptionWearPayload(entity.getId(), batch));
        return result;
    }
    public void receive(CompoundTag updates) {
        initialize();
        for (String key : updates.getAllKeys()) {
            BlockPos pos;
            try { pos = BlockPos.of(Long.parseLong(key)); } catch (NumberFormatException ignored) { continue; }
            var fault = machines.get(pos);
            if (fault != null) { fault.restoreSnapshot(updates.getCompound(key)); persist(pos, fault); }
            var rendered = entity.getContraption().getBlockEntityClientSide(pos);
            if (rendered instanceof SmartBlockEntity smart) {
                var visibleFault = smart.getBehaviour(FaultBehaviour.TYPE);
                if (visibleFault != null) visibleFault.restoreSnapshot(updates.getCompound(key));
            }
        }
    }
}

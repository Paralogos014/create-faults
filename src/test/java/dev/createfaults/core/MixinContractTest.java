package dev.createfaults.core;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

/** Checks against actual dependency bytecode without initializing Minecraft outside its loader. */
class MixinContractTest {
    private static ClassNode read(String name) throws IOException {
        try (var stream = MixinContractTest.class.getResourceAsStream("/" + name + ".class")) {
            assertNotNull(stream, "Missing dependency: " + name);
            ClassNode result = new ClassNode();
            new ClassReader(stream).accept(result, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
            return result;
        }
    }

    private static void hasMethod(ClassNode node, String name, String descriptor) {
        assertTrue(node.methods.stream().anyMatch(m -> m.name.equals(name) && m.desc.equals(descriptor)),
            node.name + " no longer exposes " + name + descriptor);
    }

    @Test void kineticMixinTargetsExistInPinnedCreate() throws IOException {
        ClassNode node = read("com/simibubi/create/content/kinetics/base/KineticBlockEntity");
        hasMethod(node, "getSpeed", "()F");
        hasMethod(node, "calculateAddedStressCapacity", "()F");
        hasMethod(node, "addToGoggleTooltip", "(Ljava/util/List;Z)Z");
        assertTrue(node.fields.stream().anyMatch(f -> f.name.equals("lastCapacityProvided") && f.desc.equals("F")));
    }

    @Test void smartBlockEntityOffersBehaviourLifecycle() throws IOException {
        ClassNode node = read("com/simibubi/create/foundation/blockEntity/SmartBlockEntity");
        hasMethod(node, "<init>", "(Lnet/minecraft/world/level/block/entity/BlockEntityType;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V");
        hasMethod(node, "attachBehaviourLate", "(Lcom/simibubi/create/foundation/blockEntity/behaviour/BlockEntityBehaviour;)V");
    }

    @Test void commonLootPathMatchesPinnedMinecraft() throws IOException {
        ClassNode node = read("net/minecraft/world/level/block/state/BlockBehaviour$BlockStateBase");
        hasMethod(node, "getDrops", "(Lnet/minecraft/world/level/storage/loot/LootParams$Builder;)Ljava/util/List;");
    }

    @Test void nativeSaveAndDisassemblyHooksExistInPinnedCreate() throws IOException {
        ClassNode node = read("com/simibubi/create/content/contraptions/AbstractContraptionEntity");
        hasMethod(node, "writeAdditional", "(Lnet/minecraft/nbt/CompoundTag;Lnet/minecraft/core/HolderLookup$Provider;Z)V");
        hasMethod(node, "disassemble", "()V");
    }

    @Test void optionalSableLifecycleTargetsExistWhenInstalled() throws IOException {
        String base = "dev/ryanhcode/sable/sublevel/";
        org.junit.jupiter.api.Assumptions.assumeTrue(getClass().getResource("/" + base + "SubLevel.class") != null, "Sable is optional");
        hasMethod(read(base + "SubLevel"), "isRemoved", "()Z");
        hasMethod(read(base + "ServerSubLevel"), "tick", "()V");
        hasMethod(read(base + "plot/heat/SubLevelHeatMapManager"), "tick", "()V");
    }
}

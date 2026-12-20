package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("create_faults")
@PrefixGameTestTemplate(false)
public final class CorruptStateGameTests {
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void incompleteStateStaysQuarantinedAcrossSaveAndRepair(GameTestHelper h) {
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        h.getLevel().setBlockAndUpdate(pos, AllBlocks.MECHANICAL_PRESS.getDefaultState());
        var f = ((SmartBlockEntity) h.getLevel().getBlockEntity(pos)).getBehaviour(FaultBehaviour.TYPE);
        var good = ChunkLifecycleGameTests.sample(f, 2);
        int cases = 0;
        for (String key : good.getAllKeys()) {
            var missing = good.copy(); missing.remove(key);
            verify(h, f, missing); cases++;
            var wrong = good.copy(); wrong.putString(key, "broken");
            // String fields require malformed resource IDs to exercise their value validation.
            if (good.get(key).getId() == 8) wrong.putString(key, "INVALID ID");
            verify(h, f, wrong); cases++;
        }
        for (String key : good.getCompound("policy").getAllKeys()) {
            var missing = good.copy(); missing.getCompound("policy").remove(key);
            verify(h, f, missing); cases++;
            var wrong = good.copy(); wrong.getCompound("policy").putString(key, "broken");
            verify(h, f, wrong); cases++;
        }
        var badFlag = good.copy(); badFlag.putByte("jammed", (byte) 2);
        verify(h, f, badFlag); cases++;
        var parent = new CompoundTag(); parent.putString(FaultBehaviour.KEY, "damaged-root");
        f.read(parent, h.getLevel().registryAccess(), false);
        h.assertTrue(f.efficiency() == 0 && !f.repairPortable(), "Wrongly typed root initialized a new machine");
        h.assertTrue(f.snapshot().getString("unreadable_original").equals("damaged-root"), "Lost original malformed root");
        var emptyParent = new CompoundTag(); emptyParent.put(FaultBehaviour.KEY, new CompoundTag());
        f.read(emptyParent, h.getLevel().registryAccess(), false);
        var quarantined = f.snapshot();
        h.assertTrue(!quarantined.isEmpty() && quarantined.contains("unreadable_original") && f.efficiency() == 0, "Empty saved root became an uninitialized machine");
        h.assertTrue(dev.createfaults.integration.BeltWear.weaker(FaultBehaviour.savedSnapshot(emptyParent), good).equals(quarantined), "Belt merge lost empty-root quarantine");
        h.assertTrue(dev.createfaults.integration.BeltWear.weaker(good, FaultBehaviour.savedSnapshot(parent)).equals(FaultBehaviour.savedSnapshot(parent)), "Belt merge lost wrongly typed root");
        f.restoreSnapshot(quarantined);
        h.assertTrue(f.snapshot().equals(quarantined) && !f.repairPortable(), "Empty-root quarantine did not survive reload");
        cases++;
        f.restoreSnapshot(good);
        h.assertTrue(f.snapshot().equals(good) && f.efficiency() > 0, "Valid snapshot could not be recovered");
        CreateFaults.LOGGER.info("FAULTS_CORRUPT_STATE_PASSED cases={} rootPreserved=true", cases + 1);
        h.succeed();
    }

    private static void verify(GameTestHelper h, FaultBehaviour f, CompoundTag broken) {
        h.assertTrue(!FaultBehaviour.validSnapshot(broken), "Accepted incomplete snapshot " + broken);
        f.restoreSnapshot(broken);
        h.assertTrue(f.efficiency() == 0 && !f.repairPortable(), "Corrupt state was runnable or repairable");
        f.tick(); f.tickPortable(true, 8);
        h.assertTrue(f.snapshot().equals(broken), "Quarantine rewrote damaged data");
        var saved = new CompoundTag();
        f.write(saved, h.getLevel().registryAccess(), false);
        f.read(saved, h.getLevel().registryAccess(), false);
        h.assertTrue(f.snapshot().equals(broken) && f.efficiency() == 0, "Save/reload cleared quarantine");
        h.assertTrue(!h.getLevel().getBlockState(f.getPos()).isAir(), "Corrupt machine was scrapped");
    }
}

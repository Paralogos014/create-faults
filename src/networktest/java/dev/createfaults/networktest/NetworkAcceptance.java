package dev.createfaults.networktest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.bag.Bags;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.gametest.FlightGameTests;
import dev.createfaults.integration.ContraptionWear;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import static dev.createfaults.gametest.FaultGameTests.*;

@GameTestHolder("create_faults_network")
@PrefixGameTestTemplate(false)
public final class NetworkAcceptance {
    private static GameTestHelper helper;
    private static ControlledContraptionEntity contraption;
    private static BlockPos machine, plot;
    private static int phase;
    private static final Set<UUID> acknowledgements = new HashSet<>();
    private static final java.util.Map<UUID, Integer> prepared = new java.util.HashMap<>();
    private static NetworkSoak soak;
    private static boolean soakDone, reconnectRequested;
    private static int lastCycle;
    private static BlockPos aircraftMotor;
    private static net.minecraft.world.item.ItemStack craftedItem;
    private static net.minecraft.world.item.ItemStack ingredient(net.minecraft.world.item.ItemStack item,double maximum,double current) {
        MachineItems.initialize(item);var state=MachineItems.snapshot(item);
        state.putDouble("maximum",maximum);state.putDouble("durability",current);
        var parent=item.get(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA).copyTag();parent.put(FaultBehaviour.KEY,state);
        item.set(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA,net.minecraft.world.item.component.CustomData.of(parent));return item;
    }
    private static FaultBehaviour stationary(BlockPos pos) { return ((SmartBlockEntity) helper.getLevel().getBlockEntity(pos)).getBehaviour(FaultBehaviour.TYPE); }
    private static FaultBehaviour portable() { return ContraptionWear.of(contraption).get(BlockPos.ZERO); }

    // Deliberately asymmetric players, identical grades with different traces, and quantities over 64.
    // Recreate only the expected value on reconnect. Never replace either saved inventory stack.
    private static void verifyBags(ServerPlayer player, boolean rejoin) {
        boolean first = player.getGameProfile().getName().equals("FaultsOne");
        var samples = Bags.REINFORCED.toStack();
        var products = Bags.PRODUCT.toStack();
        Bags.setAutomatic(samples, false);
        Bags.setAutomatic(products, false);
        for (int n : new int[]{64, first ? 9 : 12})
            Bags.insert(samples, MaterialPurity.set(new ItemStack(Items.RAW_IRON, n), 70,
                java.util.Map.of(Minerals.COAL, 30)), false);
        Bags.insert(samples, MaterialPurity.set(new ItemStack(Items.RAW_IRON, 7), 70,
            java.util.Map.of(Minerals.REDSTONE, 30)), false);
        Bags.insert(samples, new ItemStack(Items.RAW_IRON, 4), false);
        Bags.insert(samples, MaterialPurity.set(new ItemStack(Items.RAW_IRON, 2), 60), false);
        Bags.setLocked(samples, first ? 0 : 1, true);
        Bags.insert(products, MaterialPurity.set(new ItemStack(Items.IRON_INGOT, 11), 90,
            java.util.Map.of(Minerals.COAL, 10)), false);
        Bags.insert(products, MaterialPurity.set(new ItemStack(Items.IRON_INGOT, 13), 95,
            java.util.Map.of(Minerals.DIAMOND, 5)), false);
        Bags.setLocked(products, first ? 1 : 0, true);
        var inventory = player.getInventory();
        if (!rejoin) {
            inventory.setItem(33, samples);
            inventory.setItem(34, products);
        }
        helper.assertTrue(ItemStack.matches(samples, inventory.getItem(33))
            && ItemStack.matches(products, inventory.getItem(34)), "Reconnect changed bag batches, counts or locks");
        CreateFaults.LOGGER.info("NETWORK_BAGS_SERVER_PASSED player={} rejoin={} samples={} products={}",
            player.getGameProfile().getName(), rejoin, Bags.total(samples), Bags.total(products));
    }

    @GameTest(template = "empty", timeoutTicks = 72000, batch = "network")
    public static void twoRealClientsAndLateJoin(GameTestHelper h) {
        helper = h; phase = 0; contraption = null; acknowledgements.clear(); prepared.clear();
        soak = null; soakDone = false; reconnectRequested = false; lastCycle = 0;
        var recipe=(net.minecraft.world.item.crafting.CraftingRecipe)h.getLevel().getRecipeManager().byKey(ResourceLocation.parse("create_faults_crafting:inherit_crafting")).orElseThrow().value();
        craftedItem=recipe.assemble(net.minecraft.world.item.crafting.CraftingInput.of(3,1,java.util.List.of(ingredient(AllBlocks.SHAFT.asStack(),500,400),ingredient(AllBlocks.COGWHEEL.asStack(),1000,700),new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.PAPER))),h.getLevel().registryAccess());
        h.assertTrue(MachineItems.snapshot(craftedItem).getDouble("durability")==1400,"Network fixture was not crafted at 70%");
        var server = h.getLevel().getServer();
        try {
            var field = net.minecraft.server.players.PlayerList.class.getDeclaredField("maxPlayers");
            field.setAccessible(true); field.setInt(server.getPlayerList(), 2);
            server.setUsesAuthentication(false);
            server.getPlayerList().setViewDistance(3);
            server.getPlayerList().setSimulationDistance(3);
            server.getConnection().startTcpServerListener(java.net.InetAddress.getByName("127.0.0.1"), 25576);
        } catch (Exception e) { throw new AssertionError("Local multiplayer listener", e); }
        machine = h.absolutePos(MACHINE);
        // Both clients see the actual rotating stations. The observer is off axis for a second view.
        var level=h.getLevel();
        level.setDayTime(6000);
        level.setBlockAndUpdate(machine.offset(-1,0,5),net.minecraft.world.level.block.Blocks.CRAFTING_TABLE.defaultBlockState());
        level.setBlockAndUpdate(machine.offset(3,0,5),dev.createfaults.logistics.SortingDepot.BLOCK.get().defaultBlockState());
        for (int dx=-2;dx<=4;dx++) for(int dz=4;dz<=6;dz++)
            level.setBlockAndUpdate(machine.offset(dx,-1,dz),net.minecraft.world.level.block.Blocks.POLISHED_ANDESITE.defaultBlockState());
        for (int i=0;i<2;i++) {
            var pos=machine.offset(i+1,0,5);
            level.setBlockAndUpdate(pos, (i==0 ? dev.createfaults.workstation.Workstations.PURIFIER
                : dev.createfaults.workstation.Workstations.BLENDER).get().defaultBlockState());
            level.setBlockAndUpdate(pos.below(),AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING,Direction.UP));
            ((com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity)level.getBlockEntity(pos.below())).generatedSpeed.setValue(64);
        }
        // A readable speed dial at exactly the same height as the two new workstations.
        var dial=machine.offset(0,0,5);
        level.setBlockAndUpdate(dial,AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING,Direction.UP));
        ((com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity)level.getBlockEntity(dial)).generatedSpeed.setValue(128);
        // Distinct positions with permanent footing. Two overlapping players push each other
        // out of wrench reach while the second client's resources and shaders are loading.
        for (int dx=-2;dx<=3;dx++) for(int dz=1;dz<=3;dz++)
            h.getLevel().setBlockAndUpdate(machine.offset(dx,-1,dz),net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        h.setBlock(MACHINE, AllBlocks.MECHANICAL_PRESS.get());
        behaviour(h, MACHINE);
        h.setBlock(4, 1, 2, AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        h.setBlock(4, 2, 2, AllBlocks.MECHANICAL_DRILL.getDefaultState().setValue(BlockStateProperties.FACING, Direction.NORTH));
        behaviour(h, new BlockPos(4, 2, 2));
        MechanicalBearingBlockEntity bearing = h.getBlockEntity(new BlockPos(4, 1, 2));
        h.setBlock(4, 0, 2, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        BlockPos origin = h.absolutePos(new BlockPos(5, 6, 5));
        h.getLevel().setBlockAndUpdate(origin, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        h.getLevel().setBlockAndUpdate(origin.above(), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("aeronautics:andesite_propeller")).defaultBlockState().setValue(BlockStateProperties.FACING, Direction.UP));
        var aircraft = FlightGameTests.assembleAircraft(h, origin);
        plot = aircraft.propeller(); aircraftMotor = aircraft.motor();
        stationary(plot).ensureState();
        h.runAfterDelay(10, () -> {
            contraption = bearing.getMovedContraption();
            h.assertTrue(contraption != null, "Network fixture bearing did not assemble");
            condition(.35, false);
        });
        CreateFaults.LOGGER.info("CREATE_FAULTS_NETWORK_LISTENING 127.0.0.1:25576");
        h.onEachTick(() -> {
            if (contraption == null) return;
            var players = server.getPlayerList().getPlayers();
            for (var player : players) if (!java.util.Objects.equals(prepared.get(player.getUUID()), player.getId())) {
                boolean rejoin=prepared.put(player.getUUID(), player.getId()) != null;
                if (rejoin && soak != null) {
                    soak.rejoins++;
                    CreateFaults.LOGGER.info("NETWORK_REJOIN_CONFIRMED player={}", player.getName().getString());
                }
                double offset=player.getGameProfile().getName().equals("FaultsOne") ? 1.5 : -.5;
                player.teleportTo(h.getLevel(), machine.getX()+offset, machine.getY(), machine.getZ()+2.5, Set.of(),
                    (float)-Math.toDegrees(Math.atan2(2-offset,3)), (float)Math.toDegrees(Math.atan2(1.12,Math.hypot(2-offset,3))));
                player.setGameMode(GameType.CREATIVE);
                player.getInventory().selected = 0;
                player.setItemInHand(InteractionHand.MAIN_HAND, AllItems.WRENCH.asStack());
                if (!rejoin) {
                    var bag=Bags.PRODUCT.toStack();
                    Bags.setAutomatic(bag,false);
                    for(int i=0;i<3;i++)
                        Bags.insert(bag,MaterialPurity.set(new ItemStack(Items.IRON_INGOT),61+i,
                            java.util.Map.of(Minerals.REDSTONE,39-i)),false);
                    player.getInventory().setItem(7,bag);
                    if (player.getGameProfile().getName().equals("FaultsOne")) {
                        for (int i=0;i<3;i++) player.getInventory().setItem(9+i,
                            dev.createfaults.precision.MaterialPurity.set(new net.minecraft.world.item.ItemStack(
                                net.minecraft.world.item.Items.COPPER_INGOT, new int[]{8,3,7}[i]),new int[]{70,60,80}[i]));
                    }
                    player.getInventory().setItem(1,craftedItem.copy());
                    var blank=dev.createfaults.precision.MaterialPurity.set(CreateFaults.BLANK.toStack(),100);
                    player.getInventory().setItem(2,MachineItems.craft(CreateFaults.BUSHING.toStack(),java.util.List.of(blank)));
                    var ore = dev.createfaults.precision.MaterialPurity.set(new net.minecraft.world.item.ItemStack(
                        net.minecraft.world.item.Items.IRON_INGOT), 70, java.util.Map.of(dev.createfaults.api.Minerals.REDSTONE, 30));
                    player.getInventory().setItem(3, ore);
                    player.getInventory().setItem(5, dev.createfaults.precision.MaterialPurity.set(
                        new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL),
                        50, java.util.Map.of(dev.createfaults.api.Minerals.IRON,50)));
                    player.getInventory().setItem(4, MachineItems.craft(AllBlocks.CLUTCH.asStack(), java.util.List.of(
                        ore, AllBlocks.SHAFT.asStack(), AllBlocks.ANDESITE_CASING.asStack())));
                }
                else h.assertTrue(MachineItems.snapshot(craftedItem).equals(MachineItems.snapshot(player.getInventory().getItem(1))),"Reconnect reset crafted inventory item");
                verifyBags(player, rejoin);
                player.inventoryMenu.broadcastChanges();
            }
            if (soak != null) soak.tick();
            if (h.getLevel().getGameTime() % 20 != 0) return;
            if (phase == 0 && !acknowledgements.isEmpty()) {
                next(1); condition(.1, true);
                CreateFaults.LOGGER.info("CREATE_FAULTS_NETWORK_WAITING_LATE_JOIN");
            } else if (phase == 1 && acknowledgements.size() == 2) {
                for (var player : players) {
                    h.assertTrue(Bags.total(player.getInventory().getItem(7)) == 0
                        && player.getInventory().countItem(Items.BUCKET)==1,"Bad network bag debit or craft result");
                }
                CreateFaults.LOGGER.info("NETWORK_BAG_CRAFT_SERVER_PASSED players=2 batches=6 buckets=2");
                var observer=players.stream().filter(p->p.getGameProfile().getName().equals("FaultsTwo")).findFirst().orElseThrow();
                for(int grade:new int[]{74,90}) {
                    int count=observer.getInventory().items.stream().filter(item->item.is(net.minecraft.world.item.Items.COPPER_INGOT)
                        && dev.createfaults.precision.MaterialPurity.get(item)==grade).mapToInt(net.minecraft.world.item.ItemStack::getCount).sum();
                    h.assertTrue(count==(grade==74?10:8),"Shift-click lost or duplicated grade "+grade+" count="+count);
                }
                CreateFaults.LOGGER.info("FAULTS_WORKSHOP_TRANSFER_PASSED mixed=10x74 refined=8x90");
                prepareWrench();
                next(2);
                // Base and native repair use the real client's wrench packets; Sable observes a server repair.
                stationary(plot).repair();
            } else if (phase == 2 && acknowledgements.size() == 2) {
                h.assertTrue(!stationary(machine).state().jammed() && !portable().state().jammed(), "Server repair did not occur");
                h.assertTrue(stationary(machine).state().ratio() <= .1 && portable().state().ratio() <= .1, "Network repair restored durability");
                int minutes = Integer.getInteger("faults.soakMinutes", 0);
                if (minutes > 0 && !soakDone) {
                    // Fault cycles are explicitly scripted; balance is measured independently.
                    for (var fault : new FaultBehaviour[]{stationary(machine), portable(), stationary(plot)}) {
                        var state = fault.snapshot();
                        state.getCompound("policy").putDouble("failure_min", 0);
                        state.getCompound("policy").putDouble("failure_max", 0);
                        fault.restoreSnapshot(state); fault.blockEntity.sendData();
                    }
                    ((com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity)h.getLevel().getBlockEntity(aircraftMotor)).generatedSpeed.setValue(0);
                    ContraptionWear.of(contraption).sync();
                    soak = new NetworkSoak(h, machine, minutes); next(10);
                } else { next(3); condition(0, false); }
            } else if (phase == 3 && acknowledgements.size() == 2) {
                next(4);
                CreateFaults.LOGGER.info("CREATE_FAULTS_MULTIPLAYER_PASSED: two clients, late join, base/native/Sable, wrench repair, scrapping");
                for (var player : players) PacketDistributor.sendToPlayer(player, new VerificationPayload(4, new CompoundTag()));
                h.runAfterDelay(20, h::succeed);
            }
            if (phase == 4) return;
            if (soak != null && phase >= 10) {
                int stage = (phase - 10) % 3;
                if (stage == 0 && acknowledgements.size() == 2 && !reconnectRequested
                        && soak.elapsedTicks() >= Math.min(Integer.getInteger("faults.soakMinutes", 0)*600, 1200)) {
                    reconnectRequested = true; next(phase + 3);
                    var request = new CompoundTag(); request.putBoolean("reconnect", true);
                    for (var player : players) if (player.getGameProfile().getName().equals("FaultsTwo")) PacketDistributor.sendToPlayer(player, new VerificationPayload(phase, request));
                } else if (stage == 0 && acknowledgements.size() == 2 && soak.finished()) {
                    soak.complete(); soak = null; soakDone = true;
                    next(3); condition(0, false);
                } else if (stage == 0 && acknowledgements.size() == 2 && soak.elapsedTicks() - lastCycle >= 1200) {
                    next(phase + 1);
                    for (var fault : new FaultBehaviour[]{stationary(machine), portable(), stationary(plot)}) {
                        var state = fault.snapshot(); state.putBoolean("jammed", true); state.putInt("grace", 0);
                        fault.restoreSnapshot(state); fault.blockEntity.sendData();
                    }
                    ContraptionWear.of(contraption).sync();
                } else if (stage == 1 && acknowledgements.size() == 2) {
                    prepareWrench();
                    next(phase + 1); stationary(plot).repair();
                } else if (stage == 2 && acknowledgements.size() == 2) {
                    soak.cycles++; lastCycle = soak.elapsedTicks(); next(phase + 1);
                }
            }
            CompoundTag data = new CompoundTag();
            data.putLong("block", machine.asLong()); data.putLong("plot", plot.asLong());
            data.putInt("entity", contraption.getId());
            data.put("itemExpected",MachineItems.snapshot(craftedItem));
            data.putInt("stage", phase >= 10 ? (phase - 10) % 3 : phase);
            if (phase != 3) {
                data.put("blockExpected", stationary(machine).snapshot()); data.put("nativeExpected", portable().snapshot()); data.put("plotExpected", stationary(plot).snapshot());
            }
            for (var player : players) PacketDistributor.sendToPlayer(player, new VerificationPayload(phase, data));
        });
    }
    private static void next(int value) { phase = value; acknowledgements.clear(); }
    private static void prepareWrench() {
        for(var p:helper.getLevel().getServer().getPlayerList().getPlayers()) {
            if(!p.getGameProfile().getName().equals("FaultsOne")) continue;
            if(p.getEyePosition().distanceToSqr(machine.getCenter())>16)
                p.teleportTo(machine.getX()+1.5,machine.getY(),machine.getZ()+2.5);
            var inventory=p.getInventory();
            if(!inventory.getItem(0).is(CreateFaults.WRENCHES)) {
                CreateFaults.LOGGER.info("NETWORK_TOOL_REEQUIP previously={}",inventory.getItem(0));
                inventory.setItem(0,AllItems.WRENCH.asStack());
            }
            inventory.selected=0;
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket(0));
            p.inventoryMenu.broadcastChanges();
        }
    }
    private static void condition(double ratio, boolean jam) {
        for (var fault : new FaultBehaviour[]{stationary(machine), portable(), stationary(plot)}) {
            setCondition(helper, fault, ratio, jam);
            // Deliberate jams only. A random second jam after the grace window would mask a failed client assertion.
            var controlled=fault.snapshot();
            controlled.getCompound("policy").putDouble("failure_min",0);
            controlled.getCompound("policy").putDouble("failure_max",0);
            fault.restoreSnapshot(controlled);
            fault.blockEntity.sendData();
        }
        ContraptionWear.of(contraption).tick();
        ContraptionWear.of(contraption).sync();
    }
    public static void ack(ServerPlayer player, VerificationPayload packet) {
        if (helper == null || packet.phase() != phase) return;
        if (!packet.data().getBoolean("passed") || !packet.data().getBoolean("bags")) {
            helper.runAfterDelay(1, () -> helper.fail("Client failed verification: " + player.getName().getString() + " " + packet.data()));
            return;
        }
        if (acknowledgements.add(player.getUUID())) CreateFaults.LOGGER.info("NETWORK_ACK phase={} player={} {}", phase, player.getName().getString(), packet.data());
    }
}

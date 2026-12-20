package dev.createfaults.networktest;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.sync.ContraptionInteractionPacket;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.ContraptionWear;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.workstation.StationMenu;
import dev.createfaults.workstation.StationScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = CreateFaults.ID, value = Dist.CLIENT)
public final class NetworkClient {
    private static long readyAt;
    private static boolean connecting;
    private static VerificationPayload probe;
    private static int acknowledged = -1;
    private static long deadline;
    private static long repairAt;
    private static boolean reconnected;
    private static boolean reconnecting;
    public static void receive(VerificationPayload packet) {
        if (packet.data().getBoolean("reconnect") && !reconnected) {
            reconnected = true; reconnecting = true; probe = null; acknowledged = -1;
            Minecraft.getInstance().getConnection().getConnection().disconnect(net.minecraft.network.chat.Component.literal("Scripted reconnection test"));
            CreateFaults.LOGGER.info("NETWORK_CLIENT_RECONNECT_REQUESTED");
            return;
        }
        if (reconnecting) return;
        if (probe == null || probe.phase() != packet.phase()) { deadline = System.currentTimeMillis() + 20000; repairAt = 0; }
        probe = packet;
    }
    private static FaultBehaviour fault(BlockPos pos) { return BlockEntityBehaviour.get(Minecraft.getInstance().level.getBlockEntity(pos), FaultBehaviour.TYPE); }
    private static boolean matches(FaultBehaviour fault, CompoundTag expected, int stage) {
        if (fault == null || fault.state() == null || expected.isEmpty()) return false;
        var actual = fault.snapshot();
        for (String key : expected.getAllKeys()) {
            if (key.equals("durability") || key.equals("grace")) continue;
            if (!java.util.Objects.equals(actual.get(key), expected.get(key))) return false;
        }
        return Math.abs(actual.getDouble("durability") - expected.getDouble("durability")) < 5
            && Math.abs(actual.getInt("grace") - expected.getInt("grace")) <= 40
            && actual.getBoolean("jammed") == (stage == 1)
            && (stage != 2 || actual.getInt("grace") > 0);
    }
    private static boolean itemMatches(CompoundTag expected) {
        var mc=Minecraft.getInstance();var item=mc.player.getInventory().getItem(1);
        if(!expected.equals(MachineItems.snapshot(item)) || !item.isBarVisible() || item.getBarWidth()!=9) return false;
        var lines=item.getTooltipLines(net.minecraft.world.item.Item.TooltipContext.of(mc.level),mc.player,net.minecraft.world.item.TooltipFlag.Default.NORMAL);
        boolean durability=lines.stream().anyMatch(line->line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t && t.getKey().equals("create_faults.item.durability") && java.util.Arrays.equals(t.getArgs(),new Object[]{"1400.0","2000.0","70.0"}));
        boolean robustness=lines.stream().anyMatch(line->line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t && t.getKey().equals("create_faults.goggles.robustness") && java.util.Arrays.equals(t.getArgs(),new Object[]{"2.0"}));
        boolean precision=lines.stream().anyMatch(line->line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
            && t.getKey().equals("create_faults.precision.value") && java.util.Arrays.equals(t.getArgs(),new Object[]{50}));
        var part=mc.player.getInventory().getItem(2);
        if (!part.is(CreateFaults.BUSHING.get()) || dev.createfaults.precision.Precision.of(part)!=10
            || dev.createfaults.precision.MaterialPurity.get(part)!=100) return false;
        return durability&&robustness&&precision&&workshopAssets(mc);
    }
    private static boolean assetsVerified;
    private static int viewTicks;
    private static boolean originalHideGui;
    private static int dialTicks, panel, panelTicks;
    private static boolean plotChecked;
    private static boolean opening, adjusted;
    private static void capture(Minecraft mc, String name) {
        net.minecraft.client.Screenshot.grab(mc.gameDirectory,name+".png",mc.getMainRenderTarget(),
            text->CreateFaults.LOGGER.info("FAULTS_STATION_VIEW {}",text.getString()));
    }

    private static org.joml.Vector3f projected(BlockPos pos, Vec3 camera) {
        var stack = new com.mojang.blaze3d.vertex.PoseStack();
        stack.pushPose();
        if(!dev.createfaults.client.MotorProjection.anchor(stack,pos,camera)) return null;
        var origin=stack.last().pose().getTranslation(new org.joml.Vector3f());
        stack.popPose();
        if (!stack.clear()) throw new AssertionError("Unbalanced motor transform");
        return origin;
    }
    private static boolean checkProjection(Minecraft mc) {
        if(plotChecked) return true;
        var pos=BlockPos.of(probe.data().getLong("plot")).below();
        var camera=mc.gameRenderer.getMainCamera().getPosition();
        var from=projected(pos,camera);
        var to=projected(pos,camera.add(.03125,.0625,-.1875));
        if(from==null || to==null) return false;
        float error=from.sub(to).distance(.03125f,.0625f,-.1875f);
        if(error>.0001f) throw new AssertionError("Sable camera drift "+error);
        CreateFaults.LOGGER.info("FAULTS_MOTOR_PROJECTION_PASSED camera={} deltaError={}",camera,error);
        return plotChecked=true;
    }

    // Use the normal camera ray cast, station interaction, screen buttons and server menu data.
    private static boolean verifyControls(Minecraft mc, BlockPos press) {
        if (panel==2) return true;
        if (viewTicks<43 || mc.getOverlay()!=null || !checkProjection(mc)) return false;
        mc.getToasts().clear();
        boolean first=mc.getUser().getName().equals("FaultsOne");
        if (dialTicks<32) {
            BlockPos motor=press.offset(0,0,5);
            Vec3 face=Vec3.atLowerCornerOf(motor).add(dialTicks<16 ? .42 : .58,.4375,.1875);
            Vec3 delta=face.subtract(mc.player.getEyePosition());
            mc.options.hideGui=false;
            mc.player.setYRot((float)-Math.toDegrees(Math.atan2(delta.x,delta.z)));
            mc.player.setXRot((float)-Math.toDegrees(Math.atan2(delta.y,delta.horizontalDistance())));
            mc.player.yRotO=mc.player.getYRot();
            mc.player.xRotO=mc.player.getXRot();
            if (dialTicks==15 || dialTicks==31) {
                if (!(mc.hitResult instanceof BlockHitResult hit) || !hit.getBlockPos().equals(motor)
                    || hit.getDirection()!=Direction.NORTH) return false;
                capture(mc,"motor-"+dialTicks);
                CreateFaults.LOGGER.info("FAULTS_MOTOR_VIEW {} hit={}",dialTicks,hit.getLocation());
            }
            dialTicks++;
            return false;
        }
        boolean blend=panel==1;
        if(!opening) {
            if(mc.screen!=null) return false;
            mc.player.getInventory().selected=3;
            BlockPos target=press.offset(panel+1,0,5);
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                new BlockHitResult(target.getCenter().add(0,0,-.4375),Direction.NORTH,target,false));
            opening=true;
            return false;
        }
        if(!(mc.screen instanceof StationScreen screen) || !(mc.player.containerMenu instanceof StationMenu menu)
            || menu.blender()!=blend || menu.setting()<=0) return false;
        if(!adjusted && first) {
            int x=(screen.width-212)/2, y=(screen.height-228)/2;
            for(int i=0;i<(blend?2:1);i++) {
                int at=x+(blend?55:26);
                screen.mouseClicked(at,y+33,0);
                screen.mouseReleased(at,y+33,0);
            }
            screen.mouseClicked(x+58,y+115,0);
            screen.mouseReleased(x+58,y+115,0);
            for(int slot=blend?1:0;slot<=(blend?2:0);slot++)
                mc.gameMode.handleInventoryMouseClick(menu.containerId,(blend?4:2)+slot,0,
                    net.minecraft.world.inventory.ClickType.QUICK_MOVE,mc.player);
            adjusted=true;
        }
        if(menu.setting()!=(blend?3:90) || !menu.redstoneControl() || menu.effectiveSetting()!=menu.setting()) return false;
        if(first && (menu.targetPurity()!=(blend?74:90) || menu.getSlot(0).getItem().isEmpty())) return false;
        if(!first) {
            for(int i=0;i<(blend?2:1);i++) {
                var result=menu.getSlot((blend?2:1)+i).getItem();
                if (result.getCount()!=(blend?(i==0?3:7):8)
                    || dev.createfaults.precision.MaterialPurity.get(result)!=(blend?74:90)) return false;
            }
        }
        if(++panelTicks==10) {
            capture(mc,blend?"blender":"purifier");
            CreateFaults.LOGGER.info("FAULTS_PANEL_VERIFIED blend={} setting={} redstone={} editor={} purity={} count={}",
                blend,menu.setting(),menu.redstoneControl(),first,blend?74:90,blend?10:8);
        }
        if(panelTicks>=15) {
            if(!first) {
                for(int i=0;i<(blend?2:1);i++)
                    mc.gameMode.handleInventoryMouseClick(menu.containerId,(blend?2:1)+i,0,
                        net.minecraft.world.inventory.ClickType.QUICK_MOVE,mc.player);
            }
            mc.player.closeContainer();
            mc.player.getInventory().selected=0;
            mc.options.hideGui=originalHideGui;
            opening=adjusted=false;
            panelTicks=0;
            panel++;
        }
        return panel==2;
    }
    private static void verifyStations(Minecraft mc, BlockPos press) {
        if(viewTicks>=43 || mc.screen!=null || mc.getOverlay()!=null) return;
        for(int x=1;x<=2;x++) {
            var pos=press.offset(x,0,5);
            if(!(mc.level.getBlockEntity(pos) instanceof dev.createfaults.workstation.MaterialStationEntity station)
                || mc.getBlockEntityRenderDispatcher().getRenderer(station)==null || station.getSpeed()==0) return;
            var model=mc.getBlockRenderer().getBlockModel(station.getBlockState());
            if(model==mc.getModelManager().getMissingModel()) return;
        }
        if(viewTicks==0) originalHideGui=mc.options.hideGui;
        mc.options.hideGui=true;
        if(viewTicks==30 || viewTicks==41) {
            capture(mc,"workshop-"+viewTicks);
        }
        if(++viewTicks>=43) mc.options.hideGui=originalHideGui;
    }
    private static boolean workshopAssets(Minecraft mc) {
        if(assetsVerified) return true;
        var tab=CreateFaults.WORKSHOP.get();
        tab.buildContents(new net.minecraft.world.item.CreativeModeTab.ItemDisplayParameters(
            mc.level.enabledFeatures(),true,mc.level.registryAccess()));
        var items=tab.getDisplayItems();
        if(items.size()<6) return false;
        for(var entry:items) {
            if (mc.getItemRenderer().getModel(entry,mc.level,mc.player,0)==mc.getModelManager().getMissingModel()
                || !net.minecraft.client.resources.language.I18n.exists(entry.getDescriptionId())) return false;
        }
        for(int i=1;i<=8;i++) {
            var page=net.minecraft.network.chat.Component.translatable("create_faults.manual."+i);
            if(mc.font.split(page,114).size()>14 || page.getString().contains("create_faults.manual.")) return false;
        }
        CreateFaults.LOGGER.info("FAULTS_WORKSHOP_CLIENT_PASSED items={} pages=8 precision=10 purity=100",items.size());
        return assetsVerified=true;
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (connecting && mc.screen instanceof net.minecraft.client.gui.screens.DisconnectedScreen && probe == null) {
            connecting = false; readyAt = System.currentTimeMillis() + 5000;
            mc.setScreen(new TitleScreen());
        }
        if (!connecting && mc.getOverlay() == null && mc.screen != null) {
            String screen = mc.screen.getClass().getSimpleName();
            if (screen.equals("TitleScreen") || screen.equals("AccessibilityOnboardingScreen")) {
                if (readyAt == 0) readyAt = System.currentTimeMillis() + Long.getLong("faults.networkDelay", 0);
                if (System.currentTimeMillis() >= readyAt) {
                    connecting = true;
                    reconnecting = false;
                    mc.options.renderDistance().set(3); mc.options.simulationDistance().set(5);
                    mc.options.pauseOnLostFocus = false;
                    ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString("127.0.0.1:25576"), new ServerData("Fault verification", "127.0.0.1:25576", ServerData.Type.OTHER), false, null);
                }
            }
        }
        if (probe == null || mc.level == null || mc.player == null) return;
        if (probe.phase() == 4) { CreateFaults.LOGGER.info("CREATE_FAULTS_NETWORK_CLIENT_PASSED {}", mc.getUser().getName()); mc.stop(); return; }
        BlockPos block = BlockPos.of(probe.data().getLong("block"));
        verifyStations(mc,block);
        if (acknowledged == probe.phase()) return;
        BlockPos plot = BlockPos.of(probe.data().getLong("plot"));
        var entity = mc.level.getEntity(probe.data().getInt("entity"));
        var nativeEntity = entity instanceof AbstractContraptionEntity c ? c : null;
        FaultBehaviour portable = nativeEntity == null ? null : ContraptionWear.of(nativeEntity).get(BlockPos.ZERO);
        int stage = probe.data().getInt("stage");
        if (stage == 2 && mc.getUser().getName().equals("FaultsOne") && System.currentTimeMillis() > repairAt) {
            repairAt = System.currentTimeMillis() + 1000;
            // A hotbar scroll between the two client joins can leave an empty slot selected.
            // Select the wrench already issued at login before sending both interactions.
            for (int slot=0;slot<9;slot++) {
                if (mc.player.getInventory().getItem(slot).is(CreateFaults.WRENCHES)) {
                    mc.player.getInventory().selected=slot;
                    break;
                }
            }
            CreateFaults.LOGGER.info("NETWORK_REPAIR held={} player={} target={}", mc.player.getMainHandItem(), mc.player.position(),block);
            if (fault(block) != null && fault(block).state() != null && fault(block).state().jammed()) mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(block), Direction.UP, block, false));
            if (portable != null && portable.state().jammed()) net.createmod.catnip.platform.CatnipServices.NETWORK.sendToServer(new ContraptionInteractionPacket(nativeEntity, InteractionHand.MAIN_HAND, BlockPos.ZERO, Direction.UP));
        }
        boolean passed = probe.phase() == 3
            ? mc.level.getBlockState(block).isAir() && mc.level.getBlockState(plot).isAir() && nativeEntity != null && nativeEntity.getContraption().getBlocks().get(BlockPos.ZERO).state().isAir()
            : matches(fault(block), probe.data().getCompound("blockExpected"), stage) && matches(fault(plot), probe.data().getCompound("plotExpected"), stage) && matches(portable, probe.data().getCompound("nativeExpected"), stage);
        passed &= itemMatches(probe.data().getCompound("itemExpected"));
        if (probe.phase()<=1) passed &= verifyControls(mc,block);
        if (passed || System.currentTimeMillis() > deadline) {
            var data = new CompoundTag(); data.putBoolean("passed", passed);
            data.putString("workshop",viewTicks+"/"+dialTicks+"/"+panel+"/"+panelTicks+" "+mc.screen);
            data.putString("held",mc.player.getMainHandItem().toString());
            data.putDouble("distance",mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(block)));
            data.put("craftedItem",MachineItems.snapshot(mc.player.getInventory().getItem(1)));
            data.putString("block", String.valueOf(fault(block) == null ? null : fault(block).snapshot()));
            data.putString("plot", String.valueOf(fault(plot) == null ? null : fault(plot).snapshot()));
            data.putString("native", String.valueOf(portable == null ? null : portable.snapshot()));
            PacketDistributor.sendToServer(new VerificationPayload(probe.phase(), data));
            CreateFaults.LOGGER.info("NETWORK_CLIENT_ACK phase={} passed={} {}", probe.phase(), passed, data);
            acknowledged = probe.phase();
        }
    }
}

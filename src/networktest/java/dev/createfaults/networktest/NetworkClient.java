package dev.createfaults.networktest;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.AllRecipeTypes;
import com.simibubi.create.content.contraptions.sync.ContraptionInteractionPacket;
import com.simibubi.create.content.kinetics.press.PressingRecipe;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.createfaults.CreateFaults;
import dev.createfaults.bag.Bags;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Metallurgy;
import dev.createfaults.integration.ContraptionWear;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MixtureCraft;
import dev.createfaults.precision.MixtureProcessing;
import dev.createfaults.precision.WorkshopPages;
import dev.createfaults.workstation.StationMenu;
import dev.createfaults.workstation.StationScreen;
import dev.createfaults.workstation.Workstations;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import java.util.HashSet;
import java.util.List;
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
            assetsVerified = false;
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
        var ore=mc.player.getInventory().getItem(3);
        if(dev.createfaults.precision.MaterialPurity.get(ore)!=70 || !dev.createfaults.precision.MaterialPurity.impurities(ore)
                .equals(java.util.Map.of(dev.createfaults.api.Minerals.REDSTONE,30))) return false;
        var stock=dev.createfaults.precision.StockEffects.read(MachineItems.snapshot(mc.player.getInventory().getItem(4)));
        return durability && robustness && precision && stock.fraction()==30
            && dev.createfaults.api.Minerals.REDSTONE.equals(stock.role()) && workshopAssets(mc);
    }
    private static boolean assetsVerified;
    private static boolean bagMatches(Minecraft mc) {
        var samples = mc.player.getInventory().getItem(33);
        var products = mc.player.getInventory().getItem(34);
        boolean first = mc.getUser().getName().equals("FaultsOne");
        if (!samples.is(Bags.REINFORCED.get()) || !Bags.isProduct(products)
            || Bags.automatic(samples) || Bags.automatic(products)
            || Bags.total(samples) != (first ? 86 : 89) || Bags.total(products) != 24) return false;
        var ore = Bags.lots(samples);
        var metal = Bags.lots(products);
        if (ore.size() != 4 || metal.size() != 2
            || ore.stream().anyMatch(b -> !b.stack().is(Items.RAW_IRON))
            || metal.stream().anyMatch(b -> !b.stack().is(Items.IRON_INGOT))
            || ore.get(0).count() != (first ? 73 : 76) || ore.get(1).count() != 7
            || ore.get(2).count() != 4 || ore.get(3).count() != 2
            || ore.get(0).locked() != first || ore.get(1).locked() == first
            || ore.get(2).locked() || ore.get(3).locked()
            || MaterialPurity.get(ore.get(0).stack()) != 70 || MaterialPurity.get(ore.get(1).stack()) != 70
            || MaterialPurity.share(ore.get(0).stack(), Minerals.COAL) != 30
            || MaterialPurity.share(ore.get(1).stack(), Minerals.REDSTONE) != 30
            || MaterialPurity.has(ore.get(2).stack()) || !MaterialPurity.has(ore.get(3).stack())
            || MaterialPurity.get(ore.get(3).stack()) != 60) return false;
        return metal.get(0).locked() != first && metal.get(1).locked() == first
            && metal.get(0).count() == 11 && metal.get(1).count() == 13
            && MaterialPurity.share(metal.get(0).stack(), Minerals.COAL) == 10
            && MaterialPurity.share(metal.get(1).stack(), Minerals.DIAMOND) == 5
            && metal.stream().allMatch(b -> Metallurgy.grade(b.stack()) == Metallurgy.Grade.MEDIUM)
            && Bags.extract(samples, first ? 0 : 1, 1, true).isEmpty()
            && Bags.extract(products, first ? 1 : 0, 1, true).isEmpty();
    }
    private static int viewTicks;
    private static boolean originalHideGui;
    private static int dialTicks, panel, panelTicks, panelReady;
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
        if (panel==2) return verifyBagControls(mc,press);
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
            mc.player.getInventory().selected=6; // Slot 5 holds the 50/50 coal sample.
            if (!mc.player.getMainHandItem().isEmpty()) throw new AssertionError("Station interaction needs an empty hand");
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
            // Setting packets can arrive between two client ticks before the next render.
            // Wait until the minus key has rendered its enabled state for the synced setting.
            int at=x+(blend?55:26);
            if (++panelReady < 3 || screen.children().stream().noneMatch(c ->
                c instanceof net.minecraft.client.gui.components.Button b && b.active && b.isMouseOver(at,y+33))) return false;
            for(int i=0;i<(blend?2:1);i++) {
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
            panelReady=0;
            panelTicks=0;
            panel++;
        }
        return false;
    }
    private static int bagStage, bagTicks;
    private static void click(net.minecraft.client.gui.screens.Screen screen, int x, int y) {
        screen.mouseClicked(x,y,0);
        screen.mouseReleased(x,y,0);
    }

    // Drive both real menus and their packets. Use separate stock so the rejoin checks stay independent.
    private static boolean verifyBagControls(Minecraft mc, BlockPos press) {
        var inventory=mc.player.getInventory();
        var bag=inventory.getItem(7);
        switch (bagStage) {
            case 0 -> {
                if (mc.screen!=null || !Bags.isProduct(bag)) return false;
                inventory.selected=7;
                mc.gameMode.useItem(mc.player,InteractionHand.MAIN_HAND);
            }
            case 1,2,3 -> {
                if (!(mc.screen instanceof dev.createfaults.bag.BagScreen screen) || Bags.batchCount(bag)!=3) return false;
                if (++bagTicks<6) return false;
                int x=(screen.width-292)/2, y=(screen.height-222)/2;
                if (bagStage==1) click(screen,x+238,y+62);
                else {
                    if (bagStage==3 && !Bags.lots(bag).getFirst().locked()) return false;
                    if (bagStage==3) capture(mc,"product-bag");
                    click(screen,x+256,y+63);
                }
            }
            case 4 -> {
                if (Bags.lots(bag).getFirst().locked()) return false;
                mc.player.closeContainer();
                inventory.selected=6;
            }
            case 5 -> {
                if (mc.screen!=null) return false;
                var target=press.offset(-1,0,5);
                mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
                    new BlockHitResult(target.getCenter().add(0,0,-.5),Direction.NORTH,target,false));
            }
            case 6 -> {
                if (!(mc.screen instanceof net.minecraft.client.gui.screens.inventory.CraftingScreen table)) return false;
                click(table,table.getGuiLeft()+143,table.getGuiTop()+15);
            }
            case 7 -> {
                if (!(mc.screen instanceof dev.createfaults.feeding.FeedScreen screen)) return false;
                for(var element : screen.children()) if(element instanceof net.minecraft.client.gui.components.EditBox box)
                    box.setValue("minecraft:bucket");
                click(screen,(screen.width-302)/2+54,(screen.height-220)/2+54);
            }
            case 8 -> {
                if (!(mc.screen instanceof dev.createfaults.feeding.FeedScreen screen)) return false;
                var confirm=screen.children().stream().filter(c -> c instanceof net.minecraft.client.gui.components.Button b
                    && b.getWidth()==85 && b.active).findFirst();
                if(confirm.isEmpty() || ++bagTicks<5) return false;
                capture(mc,"auto-fill");
                click(screen,(screen.width-302)/2+187,(screen.height-220)/2+196);
            }
            case 9 -> {
                if (!(mc.screen instanceof net.minecraft.client.gui.screens.inventory.CraftingScreen table)) return false;
                var menu=table.getMenu();
                if (!menu.getSlot(0).getItem().is(Items.BUCKET) || Bags.total(bag)!=0) return false;
                var grades=java.util.stream.IntStream.rangeClosed(1,9).mapToObj(i->menu.getSlot(i).getItem())
                    .filter(it->it.is(Items.IRON_INGOT)).map(MaterialPurity::get).sorted().toList();
                if(!grades.equals(List.of(61,62,63))) throw new AssertionError("Unexpected bag grades "+grades);
                mc.gameMode.handleInventoryMouseClick(menu.containerId,0,0,net.minecraft.world.inventory.ClickType.QUICK_MOVE,mc.player);
            }
            case 10 -> {
                if(inventory.countItem(Items.BUCKET)!=1 || Bags.total(bag)!=0) return false;
                mc.player.closeContainer();
                inventory.selected=0;
                CreateFaults.LOGGER.info("NETWORK_BAG_CRAFT_CLIENT_PASSED bucket=1 grades=61,62,63 lockRoundTrip=true");
            }
            default -> { return true; }
        }
        bagTicks=0;
        bagStage++;
        CreateFaults.LOGGER.info("NETWORK_BAG_MENU stage={}",bagStage);
        return false;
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
    private static boolean automaticRecipes(Minecraft mc, ItemStack coal) {
        var level = mc.level;
        var sample = coal.copyWithCount(1);
        var grid = CraftingInput.of(3, 2, List.of(
            new ItemStack(Items.IRON_NUGGET), new ItemStack(Items.IRON_NUGGET), new ItemStack(Items.IRON_NUGGET),
            sample.copy(), AllItems.ANDESITE_ALLOY.asStack(), sample.copy()));
        var craft = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level);
        if (craft.isEmpty() || !(craft.get().value() instanceof MixtureCraft recipe)) return false;
        var brackets = recipe.assemble(grid, level.registryAccess());
        if (!brackets.is(AllBlocks.METAL_BRACKET.asItem()) || brackets.getCount() != 2
            || recipe.getRemainingItems(grid).stream().anyMatch(stack -> !stack.isEmpty())) return false;

        var input = new SingleRecipeInput(sample.copy());
        var press = AllRecipeTypes.PRESSING.<SingleRecipeInput, PressingRecipe>find(input, level);
        if (press.isEmpty() || !MixtureProcessing.isSubstitute(press.get().value())) return false;
        var pressing = press.get().value();
        if (!pressing.matches(input, level) || pressing.matches(new SingleRecipeInput(new ItemStack(Items.COAL)), level))
            return false;
        var sheet = pressing.assemble(input, level.registryAccess());
        if (!sheet.is(AllItems.IRON_SHEET.asItem()) || sheet.getCount() != 1
            || Mixtures.share(sheet, Minerals.IRON) != 50 || Mixtures.share(sheet, Minerals.COAL) != 50
            || !ItemStack.matches(input.item(), sample) || !ItemStack.matches(grid.getItem(3), sample)
            || !ItemStack.matches(grid.getItem(5), sample)) return false;
        CreateFaults.LOGGER.info("FAULTS_AUTO_MIXTURES_CLIENT_PASSED player={} lang={} brackets={} iron_sheet={} sheet_coal={}",
            mc.getUser().getName(), mc.getLanguageManager().getSelected(), brackets.getCount(),
            Mixtures.share(sheet, Minerals.IRON), Mixtures.share(sheet, Minerals.COAL));
        return true;
    }

    private static boolean workshopTips(Minecraft mc) {
        var inventory = mc.player.getInventory();
        var context = Item.TooltipContext.of(mc.level);
        var samples = List.of(inventory.getItem(1), inventory.getItem(3), inventory.getItem(4), inventory.getItem(5),
            inventory.getItem(33), inventory.getItem(34), new ItemStack(Workstations.PURIFIER_ITEM.get()));
        int widest = 0;
        String language = mc.getLanguageManager().getSelected();
        for (var flag : List.of(TooltipFlag.Default.NORMAL, TooltipFlag.Default.ADVANCED)) {
            var keys = new HashSet<String>();
            for (var stack : samples) {
                for (var line : stack.getTooltipLines(context, mc.player, flag)) {
                    if (!(line.getContents() instanceof TranslatableContents t)
                        || !t.getKey().startsWith("create_faults.")) continue;
                    keys.add(t.getKey());
                    int width = mc.font.width(line);
                    if (width > 230 || line.getString().contains("create_faults.")) {
                        CreateFaults.LOGGER.error("FAULTS_WORKSHOP_TIP_FAILED lang={} key={} width={} text={}",
                            language, t.getKey(), width, line.getString());
                        return false;
                    }
                    widest = Math.max(widest, width);
                }
            }
            for (var key : List.of("pref.metal", "bag.capacity", "purity.value", "goggles.robustness")) {
                if (!keys.contains("create_faults." + key)) {
                    CreateFaults.LOGGER.error("FAULTS_WORKSHOP_TIP_MISSING lang={} key={}", language, key);
                    return false;
                }
            }
            for (var key : List.of("pref.bonus", "station.grade", "bag.ore", "bag.product")) {
                if (keys.contains("create_faults." + key) != flag.isAdvanced()) {
                    CreateFaults.LOGGER.error("FAULTS_WORKSHOP_TIP_MODE_FAILED lang={} key={} advanced={}",
                        language, key, flag.isAdvanced());
                    return false;
                }
            }
        }
        CreateFaults.LOGGER.info("FAULTS_WORKSHOP_TIPS_PASSED lang={} samples={} maxWidth={}", language, samples.size(), widest);
        return true;
    }

    private static boolean workshopAssets(Minecraft mc) {
        if(assetsVerified) return true;
        var tab=CreateFaults.WORKSHOP.get();
        tab.buildContents(new net.minecraft.world.item.CreativeModeTab.ItemDisplayParameters(
            mc.level.enabledFeatures(),true,mc.level.registryAccess()));
        var items=tab.getDisplayItems();
        if(items.size()<12 || items.stream().noneMatch(s -> s.is(CreateFaults.CHARGE.get()))) return false;
        if (items.stream().filter(Bags::isBag).count() != 3 || !bagMatches(mc)) return false;
        for(var entry:items) {
            if (mc.getItemRenderer().getModel(entry,mc.level,mc.player,0)==mc.getModelManager().getMissingModel()
                || !net.minecraft.client.resources.language.I18n.exists(entry.getDescriptionId())) return false;
        }
        var coal = mc.player.getInventory().getItem(5);
        if (!coal.is(Items.COAL) || Mixtures.share(coal,Minerals.IRON)!=50
            || Mixtures.share(coal,Minerals.COAL)!=50 || coal.getBurnTime(RecipeType.SMELTING)!=400) return false;
        var input = new SingleRecipeInput(coal);
        var recipes = mc.level.getRecipeManager();
        var smelt = recipes.getRecipeFor(RecipeType.SMELTING,input,mc.level);
        if (smelt.isEmpty()) return false;
        var ingot = smelt.get().value().assemble(input,mc.level.registryAccess());
        if (!ingot.is(Items.IRON_INGOT) || Mixtures.share(ingot,Minerals.COAL)!=25) return false;
        var grid = CraftingInput.of(1,2,List.of(ingot,new ItemStack(Items.STICK)));
        var craft = recipes.getRecipeFor(RecipeType.CRAFTING,grid,mc.level);
        if (craft.isEmpty()) return false;
        var torches = craft.get().value().assemble(grid,mc.level.registryAccess());
        if (!torches.is(Items.TORCH) || torches.getCount()!=1) return false;
        var lines=coal.getTooltipLines(net.minecraft.world.item.Item.TooltipContext.of(mc.level),mc.player,
            net.minecraft.world.item.TooltipFlag.Default.NORMAL);
        for (String key : List.of("burn","smelt","crafting")) {
            var id="create_faults.assay."+key;
            if (!net.minecraft.client.resources.language.I18n.exists(id) || lines.stream().noneMatch(line ->
                line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
                    && t.getKey().equals(id))) return false;
        }
        for(int i=1;i<=WorkshopPages.COUNT;i++) {
            var page=net.minecraft.network.chat.Component.translatable("create_faults.manual."+i);
            int rows = mc.font.split(page,114).size();
            if(rows>14 || page.getString().contains("create_faults.manual.")) {
                CreateFaults.LOGGER.error("FAULTS_WORKSHOP_PAGE_FAILED lang={} page={} rows={}",
                    mc.getLanguageManager().getSelected(), i, rows);
                return false;
            }
        }
        if (!workshopTips(mc) || !automaticRecipes(mc, coal)) return false;
        CreateFaults.LOGGER.info("NETWORK_BAGS_CLIENT_PASSED player={} rejoin={} oreLots=4 metalLots=2 locks=2",
            mc.getUser().getName(), reconnected);
        CreateFaults.LOGGER.info("FAULTS_WORKSHOP_CLIENT_PASSED items={} pages={} precision=10 purity=100 iron=70 redstone=30 substitute=30 coal=50 fuel=400 smelt_coal=25 torches=1 brackets=2 iron_sheet=50 sheet_coal=50",
            items.size(),WorkshopPages.COUNT);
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
            data.putBoolean("bags", bagMatches(mc));
            data.putString("workshop",viewTicks+"/"+dialTicks+"/"+panel+"/"+panelTicks+" "+mc.screen);
            if (mc.player.containerMenu instanceof StationMenu menu)
                data.putString("panel", "adjusted="+adjusted+" setting="+menu.setting()+" signal="+menu.redstoneControl()
                    +" effective="+menu.effectiveSetting()+" target="+menu.targetPurity()+" inputs="+menu.getSlot(0).getItem()
                    +","+menu.getSlot(1).getItem());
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

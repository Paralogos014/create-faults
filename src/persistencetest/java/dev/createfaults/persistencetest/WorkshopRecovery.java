package dev.createfaults.persistencetest;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.bag.Bags;
import dev.createfaults.furnace.FurnaceFire;
import dev.createfaults.logistics.DepotEntity;
import dev.createfaults.logistics.SortingDepot;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Metallurgy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import java.nio.file.Path;
import java.util.*;

import static dev.createfaults.persistencetest.PersistenceAcceptance.check;

/** Test-only battery. All real item movement is through the bag, furnace and depot.
 * Drive the actual furnace ticker to fixed interruption points, then allow the
 * real staggered depot tickers to collect the recovered outputs in the world. */
final class WorkshopRecovery {
    private static final String PHASE = System.getProperty("faults.persistencePhase");
    private static final List<Rack> racks = new ArrayList<>();
    private static final List<ResourceLocation> KINDS = List.of(Minerals.IRON, Minerals.REDSTONE, Minerals.ZINC, Minerals.DIAMOND);
    private static final int[] PRE = {59, 37, 72, 155};
    private static final int[] BASE = {144, 392, 144, 144};
    // First tick after ignition counts as a full working tick with base heat left.
    // IRON refunds floor(170/6) = 28. ZINC idles 71 ticks and earns 35,
    // then idles until its entire 72 tick budget has been spent.
    private static final int[] END = {172, 392, 216, 170};
    private static boolean active;
    private static final BlockPos DROP = new BlockPos(1042, 88, 1026);
    private static UUID dropId;
    private static net.minecraft.world.entity.item.ItemEntity drop(ServerLevel level) {
        var dropped=level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
            new net.minecraft.world.phys.AABB(DROP).inflate(2),e -> Bags.isBag(e.getItem()));
        check(dropped.size()==1 && dropped.getFirst().getUUID().equals(dropId),"Missing or duplicate dropped bag");
        return dropped.getFirst();
    }
    static void lostDrop(ServerLevel level) {
        check(level.getEntity(dropId)==null && level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
            new net.minecraft.world.phys.AABB(DROP).inflate(2),e -> Bags.isBag(e.getItem())).isEmpty(),"Damaged entity file retained a bag");
        CreateFaults.LOGGER.info("FAULTS_WORKSHOP_DROP_LOST uuid={}",dropId);
    }
    private record Rack(String name, BlockPos pos) {
        BarrelBlockEntity barrel(ServerLevel level) { return (BarrelBlockEntity) level.getBlockEntity(pos.east(4)); }
        AbstractFurnaceBlockEntity furnace(ServerLevel level,int i) {
            return (AbstractFurnaceBlockEntity) level.getBlockEntity(pos.east(i).above());
        }
        DepotEntity depot(ServerLevel level,int i) { return (DepotEntity) level.getBlockEntity(pos.east(i)); }

        CompoundTag sample(ServerLevel level) {
            var result = new CompoundTag();
            result.put("storage",barrel(level).saveWithFullMetadata(level.registryAccess()));
            for (int i=0;i<4;i++) {
                result.put("depot"+i,depot(level,i).saveWithFullMetadata(level.registryAccess()));
                result.put("furnace"+i,furnace(level,i).saveWithFullMetadata(level.registryAccess()));
            }
            return result;
        }
    }
    private static ItemStack raw(int n) {
        return MaterialPurity.set(new ItemStack(Items.RAW_IRON,n),70,Map.of(Minerals.COAL,30));
    }
    private static ItemStack fuel(int i) {
        int coal=i==1?70:30;
        return MaterialPurity.set(new ItemStack(Items.COAL),coal,Map.of(KINDS.get(i),100-coal));
    }
    private static ItemStack locked(String label, boolean metal) {
        var stack=MaterialPurity.set(new ItemStack(metal?Items.IRON_INGOT:Items.RAW_IRON),69,Map.of(Minerals.REDSTONE,31));
        stack.set(DataComponents.CUSTOM_NAME,Component.literal(label));
        return stack;
    }
    private static void put(ItemStack bag,ItemStack stock) {
        check(Bags.insert(bag,stock,false).isEmpty(),"Unexpected bag overflow");
    }
    private static CompoundTag drive(ServerLevel level, AbstractFurnaceBlockEntity furnace,int ticks) {
        for (int i=0;i<ticks;i++)
            AbstractFurnaceBlockEntity.serverTick(level,furnace.getBlockPos(),furnace.getBlockState(),furnace);
        furnace.setChanged();
        return furnace.saveWithoutMetadata(level.registryAccess());
    }

    static void seed(ServerLevel level,BlockPos origin,boolean plot) {
        var rack=new Rack(plot?"sable":"ground",origin.east(3));
        if (!plot) {
            var loose=Bags.REINFORCED.toStack();
            put(loose,locked("drop",false).copyWithCount(17));
            put(loose,raw(19));
            Bags.setLocked(loose,0,true);
            var item=new net.minecraft.world.entity.item.ItemEntity(level,DROP.getX()+.5,DROP.getY()+.5,DROP.getZ()+.5,loose);
            item.setNoGravity(true);
            item.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            item.setNeverPickUp();
            item.setUnlimitedLifetime();
            dropId=item.getUUID();
            check(level.addFreshEntity(item),"Could not spawn test bag");
        }
        racks.add(rack);
        level.setBlockAndUpdate(rack.pos.east(4),Blocks.BARREL.defaultBlockState());
        var samples=Bags.SAMPLE.toStack();
        put(samples,locked(rack.name,false).copyWithCount(64));
        put(samples,locked(rack.name,false).copyWithCount(36));
        Bags.setLocked(samples,0,true);
        Bags.setAutomatic(samples,false);
        put(samples,raw(32));
        rack.barrel(level).setItem(0,samples);
        rack.barrel(level).setItem(1,Bags.REINFORCED.toStack());
        for (int i=0;i<4;i++) {
            level.setBlockAndUpdate(rack.pos.east(i),SortingDepot.BLOCK.get().defaultBlockState());
            level.setBlockAndUpdate(rack.pos.east(i).above(),(i==1?Blocks.BLAST_FURNACE:Blocks.FURNACE).defaultBlockState());
            var product=Bags.PRODUCT.toStack();
            put(product,locked(rack.name+"-"+i,true).copyWithCount(7));
            Bags.setLocked(product,0,true);
            var depot=rack.depot(level,i);
            check(depot.install(product) && product.isEmpty(),"Product bag install");
            depot.sample(MaterialPurity.set(new ItemStack(Items.IRON_INGOT),85,Map.of(Minerals.COAL,15)));
            for(int n=0;n<4;n++) depot.cycle(); // same steel grade
        }
    }

    static void prime(ServerLevel level) {
        check(!active,"Tried to overwrite a burning furnace");
        for(var rack:racks) {
            var samples=rack.barrel(level).getItem(0);
            for(int i=0;i<4;i++) {
                var furnace=rack.furnace(level,i);
                check(furnace.isEmpty() && drive(level,furnace,0).getInt("BurnTime")==0,"Live furnace before test");
                var feed=Bags.extract(samples,1,1,false);
                check(ItemStack.matches(feed,raw(1)),"Initial assay");
                furnace.setItem(0,feed);
                furnace.setItem(1,fuel(i));
                if (i==2) {
                    drive(level,furnace,1);
                    put(samples,furnace.removeItem(0,1)); // idle zinc
                }
                var tag=drive(level,furnace,PRE[i]-(i==2?1:0));
                var fire=tag.getCompound(FurnaceFire.KEY);
                check(fire.getString("Kind").equals(KINDS.get(i).getPath().toUpperCase(Locale.ROOT))
                    && fire.getInt("Base")==BASE[i] && fire.getInt("Spent")>0
                    && fire.contains("Finish")==(i==3) && furnace.getItem(1).isEmpty()
                    && furnace.getItem(2).isEmpty(),"Missing real fire "+i+": "+tag);
            }
            rack.barrel(level).setChanged();
        }
        active=true;
    }

    static void capture(ServerLevel level,CompoundTag next) {
        if (racks.isEmpty()) return;
        next.putUUID("droppedId",dropId);
        next.put("dropped",drop(level).getItem().save(level.registryAccess()));
        captureRacks(level,next);
    }
    private static void captureRacks(ServerLevel level,CompoundTag next) {
        var all=new CompoundTag();
        for(var rack:racks) all.put(rack.name,rack.sample(level));
        next.put("workshop",all);
        next.putBoolean("workshopRunning",active);
    }

    static void verify(ServerLevel level,CompoundTag manifest) throws java.io.IOException {
        if (!manifest.contains("workshop")) return; // legacy production recovery fixture
        var blocks=manifest.getCompound("blocks");
        for(String group:List.of("ground","sable")) {
            if (group.equals("sable") && !manifest.getBoolean("aeronautics")) continue;
            var origin=BlockPos.of(blocks.getCompound(group.equals("sable")?"sable_0":"static_0").getLong("pos"));
            racks.add(new Rack(group,origin.east(3)));
        }
        active=manifest.getBoolean("workshopRunning");
        var startup=new CompoundTag();
        dropId=manifest.getUUID("droppedId");
        captureRacks(level,startup);
        check(manifest.get("workshop").equals(startup.get("workshop")),"Changed bags, controls, fire, fuel or furnace on restart: "+startup);
        NbtIo.writeCompressed(startup,Path.of("evidence","workshop-"+PHASE+"-loaded.nbt"));
        CreateFaults.LOGGER.info("FAULTS_WORKSHOP_EXACT phase={} racks={} active={}",PHASE,racks.size(),active);
        if (!active) return;
        for(var rack:racks) for(int i=0;i<4;i++) {
            var furnace=rack.furnace(level,i);
            var before=drive(level,furnace,0);
            var fire=before.getCompound(FurnaceFire.KEY);
            int roll=fire.getByte("Roll");
            var last=drive(level,furnace,END[i]-PRE[i]);
            check(last.getInt("BurnTime")==1 && drive(level,furnace,1).getInt("BurnTime")==0,
                "Fuel reset, duplicated or finished early "+i+": "+last);
            if (i==2) {
                check(furnace.isEmpty() && last.getCompound(FurnaceFire.KEY).getInt("Spent")==72,"Zinc overspent");
                continue;
            }
            var expected=MaterialPurity.set(new ItemStack(Items.IRON_INGOT),85-roll,Map.of(Minerals.COAL,15+roll));
            check(furnace.getItem(0).isEmpty() && furnace.getItem(1).isEmpty()
                && ItemStack.matches(expected,furnace.getItem(2)) && Metallurgy.grade(expected)==Metallurgy.Grade.HIGH,
                "Wrong continuation "+rack.name+" "+i+": "+last);
        }
    }

    static void collect(ServerLevel level) {
        if (!racks.isEmpty()) {
            var loose=drop(level).getItem();
            var expected=Bags.REINFORCED.toStack();
            put(expected,locked("drop",false).copyWithCount(17));
            put(expected,raw(19));
            Bags.setLocked(expected,0,true);
            check(ItemStack.matches(loose,expected),"Dropped item changed");
        }
        if (!active) return;
        for(var rack:racks) {
            var samples=rack.barrel(level).getItem(0);
            var out=rack.barrel(level).getItem(1);
            int before=Bags.total(out);
            for(int i=0;i<4;i++) {
                var depot=rack.depot(level,i);
                var preview=depot.ports().extractItem(1,64,true);
                var ingot=depot.ports().extractItem(1,64,false);
                check(ItemStack.matches(ingot,preview) && ingot.getCount()==(i==2?0:1)
                    && rack.furnace(level,i).isEmpty() && depot.ports().extractItem(1,64,false).isEmpty(),
                    "Depot failed to transfer exactly once "+rack.name+" "+i);
                if (!ingot.isEmpty()) put(out,ingot);
                var product=depot.uninstall();
                var lots=Bags.lots(product);
                check(Bags.total(product)==7 && lots.size()==1 && lots.getFirst().locked()
                    && ItemStack.matches(lots.getFirst().stack(),locked(rack.name+"-"+i,true))
                    && depot.uninstall().isEmpty() && depot.install(product),"Locked stock changed");
            }
            check(Bags.total(out)==before+3 && Bags.total(samples)+Bags.total(out)==132
                && Bags.lots(samples).getFirst().locked() && !Bags.automatic(samples),"Wrong sample balance");
            rack.barrel(level).setChanged();
        }
        active=false;
        CreateFaults.LOGGER.info("FAULTS_WORKSHOP_COLLECTED phase={} furnaces={} ingots={} locked={} replay=0",
            PHASE,racks.size()*4,racks.size()*3,racks.size()*128);
    }

    static void dirty(ServerLevel level) {
        if (racks.isEmpty()) return;
        var loose=drop(level).getItem().copy();
        check(Bags.extract(loose,1,4,false).getCount()==4,"Dirty drop");
        drop(level).setItem(loose);
        if (!active) prime(level);
        for(var rack:racks) {
            var samples=rack.barrel(level).getItem(0);
            Bags.setAutomatic(samples,true);
            Bags.setLocked(samples,0,false);
            check(Bags.extract(samples,0,9,false).getCount()==9,"No dirty sample");
            rack.barrel(level).setChanged();
            for(int i=0;i<4;i++) {
                var depot=rack.depot(level,i);
                var product=depot.uninstall();
                Bags.setLocked(product,0,false);
                check(Bags.extract(product,0,2,false).getCount()==2 && depot.install(product),"No dirty product");
                depot.cycle();
                drive(level,rack.furnace(level,i),7);
            }
        }
    }

    static void verifyDamage(ServerLevel level, BlockPos origin) {
        for(int n=3;n<=6;n++) check(!(level.getBlockEntity(origin.east(n)) instanceof DepotEntity)
            && !(level.getBlockEntity(origin.east(n).above()) instanceof AbstractFurnaceBlockEntity),"Expected missing depot and furnace");
        check(!(level.getBlockEntity(origin.east(7)) instanceof BarrelBlockEntity),"Expected missing sample barrel");
        CreateFaults.LOGGER.info("FAULTS_WORKSHOP_DAMAGE phase={} furnaces=4 depots=4 barrels=1",PHASE);
    }
}

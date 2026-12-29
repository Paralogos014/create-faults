package dev.createfaults.workstation;

import dev.createfaults.precision.BlendComposition;
import dev.createfaults.precision.BlendComposition.Lot;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;

/** Only called on batch completion, or on the client while hovering over the estimate. */
record StationProducts(ItemStack left, ItemStack right, ItemStack overflow, int overflowSlot) {
    static StationProducts preview(ItemStack a, ItemStack b, StationBatch batch, int grade) {
        if (batch == StationBatch.CHARGE)
            return single(BlendComposition.charge(a, b)
                ? dev.createfaults.CreateFaults.CHARGE.toStack().copyWithCount(5) : ItemStack.EMPTY);
        if (batch == StationBatch.REFINE)
            return single(MaterialPurity.set(a.copyWithCount(1), grade));
        if (BlendComposition.powder(b))
            return single(BlendComposition.dilute(a.copyWithCount(batch.left()), batch.left(), batch.total()));

        // The right lot receives primary remainder points first, preserving the old extraction order.
        int extra = batch.remainder(MaterialPurity.get(a), MaterialPurity.get(b));
        int highA = Math.max(0, extra - batch.right());
        int highB = Math.min(extra, batch.right());
        var lots = new ArrayList<Lot>(3);
        lots.add(new Lot(a, grade, batch.left() - highA));
        lots.add(highB == batch.right() ? new Lot(b, grade + 1, batch.right())
            : new Lot(b, grade, batch.right() - highB));
        int queued = 0;
        if (highA > 0) {
            lots.add(new Lot(a, grade + 1, highA));
            queued = 2;
        } else if (highB > 0 && highB < batch.right()) {
            lots.add(new Lot(b, grade + 1, highB));
            queued = 3;
        }
        var products = BlendComposition.distribute(a, batch.left(), b, batch.right(), lots);
        if (products.isEmpty()) return single(ItemStack.EMPTY);
        return new StationProducts(products.getFirst(), products.get(1),
            queued == 0 ? ItemStack.EMPTY : products.getLast(), queued);
    }

    private static StationProducts single(ItemStack stack) {
        return new StationProducts(stack, ItemStack.EMPTY, ItemStack.EMPTY, 0);
    }
}

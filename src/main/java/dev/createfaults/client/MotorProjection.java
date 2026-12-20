package dev.createfaults.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.createfaults.CreateFaults;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Position;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import java.lang.reflect.Method;

/** Optional Sable client integration. Never link sublevel types on a Create-only client. */
public final class MotorProjection {
    private MotorProjection() {}

    private record Access(Object helper, Method containing, Method pose, Method project, Method rotation, Method scale) {
        static Access find() {
            if (!ModList.get().isLoaded("sable")) return null;
            try {
                Object helper = Class.forName("dev.ryanhcode.sable.Sable").getField("HELPER").get(null);
                Method containing = helper.getClass().getMethod("getContainingClient", Position.class);
                Method pose = containing.getReturnType().getMethod("renderPose");
                Class<?> type = pose.getReturnType();
                return new Access(helper, containing, pose, type.getMethod("transformPosition", Vector3d.class),
                    type.getMethod("orientation"), type.getMethod("scale"));
            } catch (ReflectiveOperationException | LinkageError error) {
                CreateFaults.LOGGER.warn("Using the default creative motor projection", error);
                return null;
            }
        }
    }
    private static Access access = Access.find();

    /** Replace only the translation inside Create's just-pushed value box, keeping the parent view intact. */
    public static boolean anchor(PoseStack poses, BlockPos block, Vec3 camera) {
        if (access == null) return false;
        try {
            Object body = access.containing.invoke(access.helper, block.getCenter());
            if (body == null) return false;
            Object pose = access.pose.invoke(body);
            // Project the corner in doubles first. Camera-sized intermediate floats lose fractions of a block.
            Vector3d relative = new Vector3d(block.getX(), block.getY(), block.getZ());
            access.project.invoke(pose, relative);
            relative.sub(camera.x, camera.y, camera.z);
            Quaternionf rotation = new Quaternionf((Quaterniondc) access.rotation.invoke(pose));
            Vector3dc scale = (Vector3dc) access.scale.invoke(pose);
            if (!relative.isFinite() || !rotation.isFinite() || !scale.isFinite()) return false;
            poses.popPose();
            poses.pushPose();
            poses.translate(relative.x, relative.y, relative.z);
            poses.mulPose(rotation);
            poses.scale((float)scale.x(), (float)scale.y(), (float)scale.z());
            return true;
        } catch (ReflectiveOperationException | ClassCastException error) {
            access = null;
            CreateFaults.LOGGER.warn("Falling back to the default creative motor projection", error);
            return false;
        }
    }
}

package me.bright.videoplayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Finds the block screen in the world from two corner markers, which can be
 * signs (any kind) with a line that says "EMP", or item frames (plain or glow)
 * holding an enchanted golden apple, under any name. The two markers must line
 * up on one flat surface. Nearby loaded chunks are checked about once a second
 * and the nearest valid pair wins; pairs wider or taller than {@link #MAX_SIZE}
 * blocks are ignored, so nobody can cover an area with a giant screen.
 *
 * <p>Marker positions only live in memory, to draw the screen where the markers
 * are. They are never saved, shown, logged or sent anywhere.
 */
final class ScreenMarkers {
    static final String SIGN_TEXT = "EMP";
    static final int MAX_SIZE = 64;
    private static final int SCAN_INTERVAL_TICKS = 20;
    private static final int MAX_CHUNK_RADIUS = 10;
    private static final int MAX_MARKERS = 64;

    /**
     * One marker: its block, the way its front faces, and whether it sits flat against
     * the block behind it (wall signs and item frames) rather than in the middle of its block.
     */
    record Marker(BlockPos pos, Vec3 front, boolean backMounted) {
    }

    /** Two markers at opposite corners, and the axis the screen faces along. */
    record Pair(Marker a, Marker b, Direction.Axis normal) {
    }

    private Pair pair;
    private int ticks;
    private int found;

    Pair pair() {
        return pair;
    }

    /** How many markers the last check found nearby. */
    int markersFound() {
        return found;
    }

    void clear() {
        pair = null;
        found = 0;
    }

    void tick(ClientLevel level, Vec3 viewer, int renderDistanceChunks) {
        if (ticks++ % SCAN_INTERVAL_TICKS == 0) {
            scan(level, viewer, renderDistanceChunks);
        }
    }

    /** Checks nearby loaded chunks for markers and picks the nearest valid pair. */
    void scan(ClientLevel level, Vec3 viewer, int renderDistanceChunks) {
        if (level == null || viewer == null) {
            clear();
            return;
        }
        int radius = Math.max(1, Math.min(MAX_CHUNK_RADIUS, renderDistanceChunks));
        List<Marker> markers = new ArrayList<>();
        findSigns(level, viewer, radius, markers);
        findFrames(level, viewer, radius, markers);
        found = markers.size();
        pair = nearestPair(markers, viewer);
    }

    private static void findSigns(ClientLevel level, Vec3 viewer, int radius, List<Marker> markers) {
        ChunkPos centre = new ChunkPos(BlockPos.containing(viewer));
        for (int cx = centre.x - radius; cx <= centre.x + radius && markers.size() < MAX_MARKERS; cx++) {
            for (int cz = centre.z - radius; cz <= centre.z + radius && markers.size() < MAX_MARKERS; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity entity : chunk.getBlockEntities().values()) {
                    if (entity instanceof SignBlockEntity sign && saysMarker(sign)) {
                        Marker marker = describe(sign);
                        if (marker != null) {
                            markers.add(marker);
                        }
                    }
                }
            }
        }
    }

    private static void findFrames(ClientLevel level, Vec3 viewer, int radius, List<Marker> markers) {
        double reach = radius * 16.0;
        AABB area = new AABB(viewer.x - reach, viewer.y - reach, viewer.z - reach,
            viewer.x + reach, viewer.y + reach, viewer.z + reach);
        // ItemFrame also covers glow item frames.
        for (ItemFrame frame : level.getEntitiesOfClass(ItemFrame.class, area,
            candidate -> candidate.getItem().is(Items.ENCHANTED_GOLDEN_APPLE))) {
            if (markers.size() >= MAX_MARKERS) {
                return;
            }
            Direction facing = frame.getDirection();
            Vec3 front = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
            markers.add(new Marker(frame.getPos().immutable(), front, true));
        }
    }

    private static boolean saysMarker(SignBlockEntity sign) {
        return hasMarkerLine(sign.getFrontText()) || hasMarkerLine(sign.getBackText());
    }

    private static boolean hasMarkerLine(SignText text) {
        for (int line = 0; line < 4; line++) {
            String value = text.getMessage(line, false).getString().trim();
            if (value.toUpperCase(Locale.ROOT).equals(SIGN_TEXT)) {
                return true;
            }
        }
        return false;
    }

    private static Marker describe(SignBlockEntity sign) {
        BlockState state = sign.getBlockState();
        if (!(state.getBlock() instanceof SignBlock block)) {
            return null;
        }
        // Yaw 0 means the front faces south (+Z); this holds for wall, standing and hanging signs.
        double yaw = Math.toRadians(block.getYRotationDegrees(state));
        Vec3 front = new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw));
        return new Marker(sign.getBlockPos().immutable(), front, block instanceof WallSignBlock);
    }

    private static Pair nearestPair(List<Marker> markers, Vec3 viewer) {
        Pair best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < markers.size(); i++) {
            for (int j = i + 1; j < markers.size(); j++) {
                Pair candidate = pairOf(markers.get(i), markers.get(j));
                if (candidate == null) {
                    continue;
                }
                double distance = centre(candidate).distanceToSqr(viewer);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = candidate;
                }
            }
        }
        return best;
    }

    /** Two markers form a screen when they line up on one plane and the screen isn't too big. */
    private static Pair pairOf(Marker a, Marker b) {
        BlockPos p = a.pos();
        BlockPos q = b.pos();
        if (p.equals(q)) {
            return null;
        }
        List<Direction.Axis> shared = new ArrayList<>();
        for (Direction.Axis axis : Direction.Axis.values()) {
            if (p.get(axis) == q.get(axis)) {
                shared.add(axis);
            }
        }
        if (shared.isEmpty()) {
            return null;
        }
        Direction.Axis normal = shared.get(0);
        if (shared.size() > 1) {
            // A one-block-wide screen: face the way the markers face.
            double bestComponent = -1.0;
            for (Direction.Axis axis : shared) {
                double component = Math.abs(component(a.front(), axis));
                if (component > bestComponent) {
                    bestComponent = component;
                    normal = axis;
                }
            }
        }
        for (Direction.Axis axis : Direction.Axis.values()) {
            if (axis != normal && Math.abs(p.get(axis) - q.get(axis)) + 1 > MAX_SIZE) {
                return null;
            }
        }
        return new Pair(a, b, normal);
    }

    static double component(Vec3 vector, Direction.Axis axis) {
        return switch (axis) {
            case X -> vector.x;
            case Y -> vector.y;
            case Z -> vector.z;
        };
    }

    static Vec3 centre(Pair pair) {
        BlockPos p = pair.a().pos();
        BlockPos q = pair.b().pos();
        return new Vec3((p.getX() + q.getX()) / 2.0 + 0.5, (p.getY() + q.getY()) / 2.0 + 0.5,
            (p.getZ() + q.getZ()) / 2.0 + 0.5);
    }
}

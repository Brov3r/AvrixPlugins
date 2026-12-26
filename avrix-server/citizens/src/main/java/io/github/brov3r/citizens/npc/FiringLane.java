package io.github.brov3r.citizens.npc;

import zombie.characters.IsoPlayer;
import zombie.network.GameServer;

/**
 * Checks the finite segment to a validated target, including bystanders at the impact point.
 */
final class FiringLane {
    private static final double RADIUS = 0.55;

    private FiringLane() {
    }

    static boolean clear(Citizen shooter, float x, float y, Object target, CitizenIndex index) {
        double dx = x - shooter.x();
        double dy = y - shooter.y();
        int reach = (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) + RADIUS);
        for (Citizen other : index.nearby(shooter.x(), shooter.y(), reach)) {
            if (!other.id().equals(shooter.id()) && !other.id().equals(target) && other.z() == shooter.z()
                    && blocks(dx, dy, other.x() - shooter.x(), other.y() - shooter.y())) {
                return false;
            }
        }
        for (IsoPlayer player : GameServer.Players) {
            if (player != null && player != target && !player.isDead()
                    && (int) Math.floor(player.getZ()) == shooter.z()
                    && blocks(dx, dy, player.getX() - shooter.x(), player.getY() - shooter.y())) {
                return false;
            }
        }
        return true;
    }

    static boolean blocks(double dx, double dy, double px, double py) {
        double length = dx * dx + dy * dy;
        if (length == 0) {
            return true;
        }
        double projection = (px * dx + py * dy) / length;
        if (projection < 0) {
            return false;
        }
        double x = px - dx * Math.min(1, projection);
        double y = py - dy * Math.min(1, projection);
        return x * x + y * y <= RADIUS * RADIUS;
    }
}

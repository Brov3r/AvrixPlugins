package io.github.brov3r.citizens.npc;

import io.github.brov3r.citizens.network.Replication;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.types.HandWeapon;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.Item;
import zombie.scripting.objects.ItemType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Keeps ammunition per survivor across visibility changes and equips one weapon at a time.
 */
final class SurvivorArms {
    private final Map<UUID, Loadout> loadouts = new HashMap<>();
    private final Replication replication;
    private final CitizenIndex index;
    private final int spares;
    private long window = 3_000L;

    SurvivorArms(Replication replication, CitizenIndex index, int spares) {
        this.replication = replication;
        this.index = index;
        this.spares = spares;
    }

    void schedule(long interval, int population, int budget) {
        window = decisionWindow(interval, population, budget);
    }

    static long decisionWindow(long interval, int population, int budget) {
        long rotation = Math.ceilDiv(population, Math.max(1, budget));
        return Math.max(3_000L, interval * (rotation + 1));
    }

    boolean canShoot(Citizen citizen) {
        IsoPlayer actor = replication.player(citizen.id());
        if (actor == null) {
            return false;
        }
        Loadout kit = kit(citizen, actor);
        return kit.gun != null && kit.gun.getCondition() > 0
                && (kit.cycle.loaded() > 0 || kit.cycle.reserve() > 0);
    }

    boolean prepare(Citizen citizen, CombatVisual visual, Object target, long now) {
        IsoPlayer actor = replication.player(citizen.id());
        if (actor == null) {
            return false;
        }
        Loadout kit = kit(citizen, actor);
        if (!visual.strike().ranged()) {
            kit.cancel();
            HandWeapon melee = kit.melee != null && kit.melee.getCondition() > 0 ? kit.melee : null;
            if (equip(actor, melee)) {
                // Remote models are rebuilt on the next client update after an equipment change.
                kit.changed = true;
                kit.facing = visual;
                kit.updatedAt = now;
                return false;
            }
            return true;
        }
        if (kit.gun == null || kit.gun.getCondition() <= 0) {
            return false;
        }
        kit.cycle.schedule(window);
        WeaponCycle.Step previous = kit.cycle.step();
        WeaponCycle.Step next = kit.cycle.prepare(target, now);
        if (next == WeaponCycle.Step.EMPTY) {
            return false;
        }
        kit.changed = equip(actor, kit.gun) || previous != next;
        kit.updateAmmo();
        kit.facing = visual;
        kit.updatedAt = now;
        actor.setIsAiming(next != WeaponCycle.Step.RELOAD);
        actor.setPerformingAnAction(next == WeaponCycle.Step.RELOAD);
        return next == WeaponCycle.Step.FIRE;
    }

    private Loadout kit(Citizen citizen, IsoPlayer actor) {
        Loadout kit = loadouts.computeIfAbsent(citizen.id(), ignored -> new Loadout());
        if (kit.actor != actor) {
            kit.bind(actor, citizen, spares);
        }
        return kit;
    }

    private static boolean equip(IsoPlayer actor, HandWeapon weapon) {
        HandWeapon secondary = weapon != null && weapon.isTwoHandWeapon() ? weapon : null;
        if (actor.getPrimaryHandItem() == weapon && actor.getSecondaryHandItem() == secondary) {
            return false;
        }
        if (actor.getPrimaryHandItem() != weapon) {
            actor.setPrimaryHandItem(weapon);
        }
        if (actor.getSecondaryHandItem() != secondary) {
            actor.setSecondaryHandItem(secondary);
        }
        return true;
    }

    void fired(UUID id) {
        Loadout kit = loadouts.get(id);
        if (kit == null || kit.cycle == null) {
            return;
        }
        kit.cycle.fired();
        kit.updateAmmo();
        kit.cancel();
    }

    CombatVisual pending(UUID id, long now) {
        Loadout kit = loadouts.get(id);
        return kit != null && kit.facing != null && kit.updatedAt == now ? kit.facing : null;
    }

    boolean busy(UUID id) {
        Loadout kit = loadouts.get(id);
        return kit != null && kit.facing != null;
    }

    boolean changed(UUID id) {
        Loadout kit = loadouts.get(id);
        return kit != null && kit.changed;
    }

    void cancel(UUID id, long now) {
        Loadout kit = loadouts.get(id);
        if (kit != null && kit.facing != null) {
            kit.cancel();
            Citizen citizen = index.get(id);
            if (citizen != null && replication.active(id)) {
                replication.motion(citizen, 0f, now);
            }
        }
    }

    void refresh(long now) {
        for (Map.Entry<UUID, Loadout> entry : loadouts.entrySet()) {
            Loadout kit = entry.getValue();
            if (kit.actor == null) {
                continue;
            }
            if (replication.player(entry.getKey()) != kit.actor) {
                kit.detach();
            } else if (kit.facing != null && (now < kit.updatedAt || now - kit.updatedAt > window)) {
                cancel(entry.getKey(), now);
            }
        }
    }

    void forget(UUID id) {
        loadouts.remove(id);
    }

    void clear() {
        loadouts.clear();
    }

    private static final class Loadout {
        private IsoPlayer actor;
        private HandWeapon gun;
        private HandWeapon melee;
        private WeaponCycle cycle;
        private CombatVisual facing;
        private boolean changed;
        private long updatedAt;

        private void bind(IsoPlayer player, Citizen citizen, int spares) {
            detach();
            actor = player;
            if (player.getPrimaryHandItem() instanceof HandWeapon held) {
                select(held);
            }
            for (String type : citizen.loot()) {
                if (gun != null && melee != null) {
                    break;
                }
                Item script = ScriptManager.instance.FindItem(type);
                if (script == null || script.getItemType() != ItemType.WEAPON) {
                    continue;
                }
                InventoryItem item = InventoryItemFactory.CreateItem(type);
                if (item instanceof HandWeapon weapon) {
                    select(weapon);
                }
            }
            if (gun != null) {
                if (cycle == null) {
                    int capacity = gun.getMaxAmmo() > 0 ? gun.getMaxAmmo() : gun.getClipSize();
                    cycle = new WeaponCycle(capacity, spares);
                }
                updateAmmo();
            }
        }

        private void select(HandWeapon weapon) {
            if (weapon.getPhysicsObject() != null || weapon.getCondition() <= 0) {
                return;
            }
            if (weapon.isRanged()) {
                if (gun == null && (weapon.getMaxAmmo() > 0 || weapon.getClipSize() > 0)) {
                    gun = weapon;
                }
            } else if (melee == null) {
                melee = weapon;
            }
        }

        private void updateAmmo() {
            boolean chambered = gun.haveChamber() && cycle.loaded() > 0;
            gun.setCurrentAmmoCount(cycle.loaded() - (chambered ? 1 : 0));
            gun.setRoundChambered(chambered);
            if (gun.getMagazineType() != null && !gun.getMagazineType().isBlank()) {
                gun.setContainsClip(true);
            }
        }

        private void cancel() {
            if (cycle != null) {
                cycle.cancel();
            }
            if (actor != null && facing != null) {
                actor.setIsAiming(false);
                actor.setPerformingAnAction(false);
            }
            facing = null;
        }

        private void detach() {
            cancel();
            gun = null;
            melee = null;
            actor = null;
        }
    }
}

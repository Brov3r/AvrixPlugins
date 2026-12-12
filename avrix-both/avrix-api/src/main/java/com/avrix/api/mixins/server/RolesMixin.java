package com.avrix.api.mixins.server;

import com.avrix.api.permissions.PermissionEvents.Reason;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.permissions.RoleDefinitionEvents;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import zombie.characters.Capability;
import zombie.characters.Roles;
import zombie.core.Color;

import java.util.ArrayList;

/**
 * Mixin for Project Zomboid's native {@link Roles} subsystem.
 */
@Mixin(Roles.class)
public class RolesMixin {

    /**
     * Prevents instantiation of the mixin class.
     */
    private RolesMixin() {
        throw new UnsupportedOperationException("Mixin classes cannot be instantiated");
    }

    /**
     * Loads startup permissions when both the role registry and world database are ready.
     *
     * @param original native registry initializer
     */
    @WrapMethod(method = "init()V")
    private static void observeInitialization(Operation<Void> original) {
        RoleDefinitionEvents.observeStartup(() -> {
            original.call();
            return PermissionsManager.loadStartupPermissionsConfig();
        });
    }

    /**
     * Observes a bulk native role save.
     *
     * @param original native save operation
     */
    @WrapMethod(method = "save()V")
    private static void observeSave(Operation<Void> original) {
        RoleDefinitionEvents.observeNative(Reason.ROLE_SAVED, original::call);
    }

    /**
     * Observes the native creation of a role.
     *
     * @param name requested role name
     * @param original native creation operation
     */
    @WrapMethod(method = "addRole(Ljava/lang/String;)V")
    private static void observeCreation(String name, Operation<Void> original) {
        RoleDefinitionEvents.observeNative(Reason.ROLE_CREATED, () -> original.call(name));
    }

    /**
     * Observes the native removal of a role and its default mappings.
     *
     * @param name name of the role to remove
     * @param actor administrator supplied by the game
     * @param original native removal operation
     */
    @WrapMethod(method = "deleteRole(Ljava/lang/String;Ljava/lang/String;)V")
    private static void observeRemoval(String name, String actor, Operation<Void> original) {
        RoleDefinitionEvents.observeNative(Reason.ROLE_REMOVED, () -> original.call(name, actor));
    }

    /**
     * Observes a native change to role ordering.
     *
     * @param direction direction supplied by the game
     * @param name name of the role being moved
     * @param original native move operation
     */
    @WrapMethod(method = "moveRole(BLjava/lang/String;)V")
    private static void observeMove(byte direction, String name, Operation<Void> original) {
        RoleDefinitionEvents.observeNative(Reason.ROLES_REORDERED, () -> original.call(direction, name));
    }

    /**
     * Observes a native default-role selection.
     *
     * @param slot default slot supplied by the game
     * @param name name of the selected role
     * @param original native default-role setter
     */
    @WrapMethod(method = "setDefaultRoleFor(Ljava/lang/String;Ljava/lang/String;)V")
    private static void observeDefault(String slot, String name, Operation<Void> original) {
        RoleDefinitionEvents.observeNative(Reason.DEFAULT_ROLE_CHANGED, () -> original.call(slot, name));
    }

    /**
     * Observes edits made by the native role editor.
     *
     * @param name name of the role being edited
     * @param description new description
     * @param color new role color
     * @param capabilities new native capabilities
     * @param original native edit operation
     */
    @WrapMethod(method = "setupRole(Ljava/lang/String;Ljava/lang/String;Lzombie/core/Color;Ljava/util/ArrayList;)V")
    private static void observeEdit(String name, String description, Color color,
                                    ArrayList<Capability> capabilities, Operation<Void> original) {
        RoleDefinitionEvents.observeNative(Reason.ROLE_EDITED,
                () -> original.call(name, description, color, capabilities));
    }
}

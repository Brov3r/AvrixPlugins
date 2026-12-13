package io.github.brov3r.survivex.access;

import com.avrix.api.permissions.ExtendedRole;
import org.junit.jupiter.api.Test;
import zombie.characters.Role;
import zombie.core.Color;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies role lookup, inheritance cycle detection, protection rules and value formatting.
 * <p>
 * The tests use plain role instances and explicit default lists, so they do not need a running
 * server, database or configured role registry.
 */
class RoleGraphTest {

    @Test
    void findsRolesWithoutRegardToCase() {
        ExtendedRole vip = new ExtendedRole("VIP");
        ExtendedRole moderator = new ExtendedRole("moderator");
        List<Role> roles = List.of(vip, moderator);

        assertSame(vip, RoleGraph.find(roles, "vip"));
        assertSame(vip, RoleGraph.find(roles, " Vip "));
        assertSame(moderator, RoleGraph.find(roles, "MODERATOR"));
        assertNull(RoleGraph.find(roles, "missing"));
        assertNull(RoleGraph.find(roles, " "));
        assertNull(RoleGraph.find(roles, null));
    }

    @Test
    void detectsDirectSelfAndIndirectCycles() {
        ExtendedRole alpha = new ExtendedRole("alpha");
        ExtendedRole beta = new ExtendedRole("beta");
        ExtendedRole gamma = new ExtendedRole("gamma");
        List<Role> roles = new ArrayList<>(List.of(alpha, beta, gamma));

        alpha.addParent("beta");
        assertTrue(RoleGraph.createsCycle(beta, alpha, roles), "A direct two-role cycle must be rejected");

        beta.addParent("gamma");
        assertTrue(RoleGraph.createsCycle(gamma, alpha, roles), "An indirect three-role cycle must be rejected");
        assertTrue(RoleGraph.createsCycle(gamma, gamma, roles), "A self reference must be rejected");
        assertFalse(RoleGraph.createsCycle(alpha, gamma, roles), "An acyclic parent must be accepted");
    }

    @Test
    void detectsCyclesThroughNamesInAnyCase() {
        ExtendedRole parent = new ExtendedRole("Parent");
        ExtendedRole child = new ExtendedRole("Child");
        ExtendedRole other = new ExtendedRole("Other");
        List<Role> roles = List.of(parent, child, other);

        parent.addParent("OTHER");
        other.addParent("child");
        assertTrue(RoleGraph.createsCycle(child, parent, roles),
                "Cycle detection must resolve parent names without regard to case");
    }

    @Test
    void listsRolesThatStillReferenceTheRoleAsParent() {
        ExtendedRole base = new ExtendedRole("base");
        ExtendedRole first = new ExtendedRole("first");
        ExtendedRole second = new ExtendedRole("second");
        List<Role> roles = List.of(first, second, base);

        first.addParent("BASE");
        List<String> referrers = RoleGraph.referrers("base", roles);
        assertEquals(List.of("first"), referrers);

        second.addParent("base");
        assertEquals(List.of("first", "second"), RoleGraph.referrers("base", roles));
        assertTrue(RoleGraph.referrers("first", roles).isEmpty(),
                "A role that only inherits must not be reported as referenced");
        assertTrue(RoleGraph.referrers("missing", roles).isEmpty());
        assertTrue(RoleGraph.referrers(null, roles).isEmpty());
    }

    @Test
    void limitsEditingToWritableCustomRolesForPlayers() {
        ExtendedRole custom = new ExtendedRole("vip");
        ExtendedRole starter = new ExtendedRole("starter");
        ExtendedRole readOnly = new ExtendedRole("frozen");
        ExtendedRole banned = new ExtendedRole("banned");
        ExtendedRole user = new ExtendedRole("user");
        ExtendedRole admin = new ExtendedRole("admin");
        ExtendedRole animal = new ExtendedRole("animal");
        ExtendedRole overseer = new ExtendedRole("overseer");
        readOnly.setReadOnly();

        List<Role> defaults = List.of(starter);
        assertTrue(RoleGraph.isWritableCustom(custom, defaults));
        assertFalse(RoleGraph.isWritableCustom(readOnly, defaults), "A read-only custom role must not be edited");
        assertFalse(RoleGraph.isWritableCustom(banned, defaults), "The banned role must not be edited");
        assertFalse(RoleGraph.isWritableCustom(user, defaults), "The user role must not be edited");
        assertFalse(RoleGraph.isWritableCustom(admin, defaults),
                "A system role must not be edited by players even without the read-only flag");
        assertFalse(RoleGraph.isWritableCustom(animal, defaults), "The animal role must not be edited");
        assertFalse(RoleGraph.isWritableCustom(overseer, defaults), "The overseer role must not be edited");
        assertFalse(RoleGraph.isWritableCustom(starter, defaults), "A default role must not be edited");
        assertFalse(RoleGraph.isWritableCustom(new Role("legacy"), defaults),
                "A plain vanilla role must not be edited");
        assertFalse(RoleGraph.isWritableCustom(null, defaults));
    }

    @Test
    void recognisesProtectedSystemRoleNames() {
        String[] protectedNames = {"animal", "banned", "user", "priority", "observer", "gm", "overseer",
                "moderator", "admin"};
        for (String name : protectedNames) {
            assertTrue(RoleGraph.isSystemRole(name), name);
            assertTrue(RoleGraph.isSystemRole(name.toUpperCase()), name);
        }
        assertFalse(RoleGraph.isSystemRole("vip"));
        assertFalse(RoleGraph.isSystemRole(""));
        assertFalse(RoleGraph.isSystemRole(null));
    }

    @Test
    void rejectsProtectedRolesAsInheritanceParents() {
        ExtendedRole user = new ExtendedRole("user");
        ExtendedRole admin = new ExtendedRole("admin");
        ExtendedRole moderator = new ExtendedRole("moderator");
        ExtendedRole banned = new ExtendedRole("banned");
        ExtendedRole priority = new ExtendedRole("priority");
        ExtendedRole animal = new ExtendedRole("animal");
        ExtendedRole custom = new ExtendedRole("vip");
        ExtendedRole defaultCustom = new ExtendedRole("starter");
        ExtendedRole readOnlyCustom = new ExtendedRole("frozen");
        readOnlyCustom.setReadOnly();

        List<Role> defaults = List.of(defaultCustom);
        assertTrue(RoleGraph.isUsableParent(user, defaults), "The plain user role must stay inheritable");
        assertTrue(RoleGraph.isUsableParent(custom, defaults));
        assertFalse(RoleGraph.isUsableParent(admin, defaults));
        assertFalse(RoleGraph.isUsableParent(moderator, defaults));
        assertFalse(RoleGraph.isUsableParent(banned, defaults));
        assertFalse(RoleGraph.isUsableParent(priority, defaults));
        assertFalse(RoleGraph.isUsableParent(animal, defaults));
        assertFalse(RoleGraph.isUsableParent(defaultCustom, defaults),
                "A custom role used by a privileged default slot must be rejected");
        assertFalse(RoleGraph.isUsableParent(readOnlyCustom, defaults));
        assertFalse(RoleGraph.isUsableParent(null, defaults));
    }

    @Test
    void validatesPermissionNodesForGrantAndRevoke() {
        assertTrue(RoleGraph.isValidPermissionNode("survivex.vip"));
        assertTrue(RoleGraph.isValidPermissionNode("-survivex.vip"));
        assertTrue(RoleGraph.isValidPermissionNode("*"));
        assertTrue(RoleGraph.isValidPermissionNode("survivex.role.*"));
        assertTrue(RoleGraph.isValidPermissionNode("-survivex.role.*"));

        String[] invalid = {"", " ", "-", "--", "a b", "a\tb", "- a", " - ", " survivex.vip", "survivex.vip ",
                null};
        for (String node : invalid) {
            assertFalse(RoleGraph.isValidPermissionNode(node), String.valueOf(node));
        }
    }

    @Test
    void formatsAndParsesColorChannels() {
        Color color = RoleGraph.parseColor("255,0,128,64").orElseThrow();
        assertEquals("255,0,128,64", RoleGraph.formatColor(color));
        assertEquals("10,20,30,255", RoleGraph.formatColor(RoleGraph.parseColor("10,20,30").orElseThrow()));
        assertEquals("255,255,255,255", RoleGraph.formatColor(null));
    }

    @Test
    void rejectsMalformedColors() {
        String[] malformed = {"", " ", "1,2", "1,2,3,4,5", "256,0,0", "-1,0,0", "a,b,c", "1.5,2,3"};
        for (String value : malformed) {
            assertTrue(RoleGraph.parseColor(value).isEmpty(), value);
        }
        assertTrue(RoleGraph.parseColor(null).isEmpty());
    }

    @Test
    void validatesRoleNamesAgainstTheVanillaLimit() {
        assertTrue(RoleGraph.isValidRoleName("vip"));
        assertTrue(RoleGraph.isValidRoleName("vip plus"));
        assertFalse(RoleGraph.isValidRoleName(""));
        assertFalse(RoleGraph.isValidRoleName("   "));
        assertFalse(RoleGraph.isValidRoleName(null));
        assertFalse(RoleGraph.isValidRoleName("a".repeat(RoleGraph.MAX_NAME_LENGTH + 1)));
        assertFalse(RoleGraph.isValidRoleName("line\nbreak"));
    }

    @Test
    void describesDurationsInTheLargestWholeUnit() {
        assertEquals("2w", RoleGraph.describeDuration(Duration.ofDays(14L)));
        assertEquals("3d", RoleGraph.describeDuration(Duration.ofDays(3L)));
        assertEquals("2h", RoleGraph.describeDuration(Duration.ofHours(2L)));
        assertEquals("90m", RoleGraph.describeDuration(Duration.ofMinutes(90L)));
        assertEquals("45s", RoleGraph.describeDuration(Duration.ofSeconds(45L)));
        assertEquals("0s", RoleGraph.describeDuration(Duration.ZERO));
        assertEquals("0s", RoleGraph.describeDuration(Duration.ofSeconds(-5L)));
        assertEquals("0s", RoleGraph.describeDuration(null));
    }
}

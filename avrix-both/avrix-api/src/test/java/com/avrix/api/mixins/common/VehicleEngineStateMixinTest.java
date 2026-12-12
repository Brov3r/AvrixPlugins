package com.avrix.api.mixins.common;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.events.SubscribeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import zombie.core.random.RandStandard;
import zombie.network.GameClient;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.BaseVehicle.engineStateTypes;
import zombie.vehicles.VehicleEngineStateChangeReason;
import zombie.vehicles.VehiclePart;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VehicleEngineStateMixinTest {
    private final VehiclePart part = mock(VehiclePart.class);
    private final BaseVehicle vehicle = mock(BaseVehicle.class);
    private final List<Transition> transitions = new ArrayList<>();
    private final Object listener = new Object() {
        @SubscribeEvent(AvrixEvents.VEHICLE_ENGINE_STATE_CHANGED)
        void onTransition(
                BaseVehicle owner, engineStateTypes previous, engineStateTypes current,
                VehicleEngineStateChangeReason reason
        ) {
            transitions.add(new Transition(owner, previous, current, reason));
        }
    };
    private boolean previousClient;

    @BeforeAll
    static void initializeGameRandomizer() {
        RandStandard.INSTANCE.init();
    }

    @BeforeEach
    void startListeningOnTheAuthoritativeSide() {
        previousClient = GameClient.client;
        GameClient.client = false;
        when(part.getOwner()).thenReturn(vehicle);
        EventManager.register(listener);
    }

    @AfterEach
    void restoreTheClientFlagAndUnregister() {
        GameClient.client = previousClient;
        EventManager.unregister(listener);
    }

    @Test
    void publishesActualTransitionsIncludingReturnToIdleWithoutAReason() throws ReflectiveOperationException {
        publishEngineTransition(
                part, engineStateTypes.Starting, engineStateTypes.StartingFailed, VehicleEngineStateChangeReason.NoPower
        );
        publishEngineTransition(part, engineStateTypes.StartingFailed, engineStateTypes.Idle, null);

        assertThat(transitions).containsExactly(
                new Transition(vehicle, engineStateTypes.Starting, engineStateTypes.StartingFailed,
                        VehicleEngineStateChangeReason.NoPower),
                new Transition(vehicle, engineStateTypes.StartingFailed, engineStateTypes.Idle, null)
        );
    }

    @Test
    void ignoresTheInitialRunningReplayAndClientSynchronization() throws ReflectiveOperationException {
        publishEngineTransition(part, engineStateTypes.Running, engineStateTypes.Running, null);
        GameClient.client = true;
        publishEngineTransition(part, engineStateTypes.Idle, engineStateTypes.Running, null);

        assertThat(transitions).isEmpty();
        verifyNoInteractions(part);
    }

    @Test
    void doesNotInspectTheOwnerWithoutSubscribers() throws ReflectiveOperationException {
        EventManager.unregister(listener);

        publishEngineTransition(part, engineStateTypes.Idle, engineStateTypes.Starting, null);

        verifyNoInteractions(part);
    }

    private static void publishEngineTransition(
            VehiclePart part, engineStateTypes previous, engineStateTypes current, VehicleEngineStateChangeReason reason
    ) throws ReflectiveOperationException {
        Method publisher = VehicleEngineStateMixin.class.getDeclaredMethod(
                "avrix$publishEngineTransition", VehiclePart.class, engineStateTypes.class, engineStateTypes.class,
                VehicleEngineStateChangeReason.class
        );
        publisher.setAccessible(true);
        publisher.invoke(null, part, previous, current, reason);
    }

    private record Transition(
            BaseVehicle vehicle, engineStateTypes previous, engineStateTypes current,
            VehicleEngineStateChangeReason reason
    ) {
    }
}

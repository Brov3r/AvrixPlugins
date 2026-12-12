package com.avrix.api.events;

import com.avrix.api.scheduler.Scheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.network.GameClient;
import zombie.network.GameServer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;

final class GroupChangeDispatch {
    private static final Logger LOGGER = LoggerFactory.getLogger(GroupChangeDispatch.class);

    private GroupChangeDispatch() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    static boolean hasListeners(String event) {
        return GameServer.server && !GameServer.coop && !GameClient.client && EventManager.hasListeners(event);
    }

    static Set<String> members(List<String> usernames, String owner) {
        Set<String> result = new HashSet<>(usernames);
        result.remove(owner);
        result.remove(null);
        return result;
    }

    static void publish(String event, Object change) {
        try {
            Scheduler.get().runNextTick(GroupChangeDispatch.class, () -> EventManager.publish(event, change));
        } catch (RejectedExecutionException exception) {
            LOGGER.debug("Could not queue {} during scheduler shutdown", event, exception);
        }
    }
}

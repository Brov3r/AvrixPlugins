package com.avrix.api.events;

import com.avrix.api.chat.ChatMessageRouted;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.network.ConnectionRejectedEvent;
import com.avrix.api.network.PacketReceivedEvent;
import com.avrix.api.network.PlayerKickedEvent;
import com.avrix.api.network.ServerDisconnectRequestedEvent;
import com.avrix.api.permissions.PermissionEvents;
import com.avrix.api.ui.OverlayAvailabilityReason;
import com.avrix.api.utils.ModerationEvent;
import com.avrix.api.utils.TemporarySanctionExpired;
import com.lixui.render.Viewport;

/**
 * Names of Avrix subsystem events, each using the {@code Avrix_} prefix.
 * <p>
 * Java listeners run synchronously on the publisher's thread. Documented argument lists are positional;
 * reference arguments are non-null unless stated otherwise.
 */
public final class AvrixEvents {

    // Server lifecycle

    /**
     * Published at most once for a running dedicated server before the game thread exits on a queued stop.
     * If shutdown bypasses that path, the JVM shutdown hook publishes it before the final save instead.
     * Soft resets do not publish this event. No arguments.
     */
    public static final String SERVER_STOPPING = "Avrix_ServerStopping";

    /**
     * Published immediately before a native dedicated-server save and after it returns normally. Listeners run
     * on the server game thread for regular saves or on the JVM shutdown hook thread for the final save.
     * A normal return does not certify durability or the success of individual writes.
     * <ol>
     * <li>{@code ServerSavePhaseEvent event} — The {@link ServerSavePhaseEvent} contains the phase
     * ({@code STARTED} or {@code RETURNED}), the shutdown flag and the elapsed nanoseconds of the save call
     * (zero for {@code STARTED}).</li>
     * </ol>
     */
    public static final String SERVER_SAVE_PHASE = "Avrix_ServerSavePhase";

    /**
     * Published on the dedicated server's command execution thread after the native reload-options command
     * returns normally. No arguments.
     */
    public static final String SERVER_OPTIONS_RELOADED = "Avrix_ServerOptionsReloaded";

    // Connections and packets

    /**
     * Published on the server after assigning a connection slot and creating its download server,
     * before sending the rest of the connection details.
     * <ol>
     * <li>{@code UdpConnection connection} — The admitted client connection.</li>
     * <li>{@code ServerWorldDatabase.LogonResult result} — The game's login result, including the authorization
     * outcome and assigned role.</li>
     * </ol>
     */
    public static final String CLIENT_CONNECT = "Avrix_ClientConnect";

    /**
     * Published when the server finishes connecting a player slot, after the player has been added to the world
     * and initial synchronization has been sent.
     * <ol>
     * <li>{@code IsoPlayer player} — The player that connected in this slot.</li>
     * <li>{@code UdpConnection connection} — The client connection that owns the slot.</li>
     * </ol>
     */
    public static final String PLAYER_CONNECTED = "Avrix_PlayerConnected";

    /**
     * Published at the start of server-side player disconnection, before the character is removed from the world.
     * <ol>
     * <li>{@code IsoPlayer player} — The player being disconnected.</li>
     * <li>{@code IConnection connection} — The connection associated with the player slot.</li>
     * </ol>
     */
    public static final String PLAYER_DISCONNECT = "Avrix_PlayerDisconnect";

    /**
     * Published when the server begins cleaning up a client connection, before removing its players and slots.
     * <ol>
     * <li>{@code UdpConnection connection} — The connection being cleaned up.</li>
     * <li>{@code String reason} — The disconnect description passed to the game, which may be {@code null}.</li>
     * </ol>
     */
    public static final String CLIENT_DISCONNECT = "Avrix_ClientDisconnect";

    /**
     * Published on the server game thread after a covered admission rejection requests a disconnect, or after
     * the refusal of an additional local player slot is sent. Requests observed on another thread are delivered
     * on a subsequent server tick. The notification does not report completed connection cleanup.
     * <ol>
     * <li>{@code ConnectionRejectedEvent event} — The {@link ConnectionRejectedEvent} contains a reason category
     * and a scope (entire connection or additional local slot). It omits the connection and login identity.</li>
     * </ol>
     */
    public static final String CONNECTION_REJECTED = "Avrix_ConnectionRejected";

    /**
     * Published on the server game thread after the native server close operation requests disconnection of an
     * already admitted connection. Requests observed on another thread are delivered on a subsequent server tick.
     * The notification records the request, without waiting for connection cleanup.
     * <ol>
     * <li>{@code ServerDisconnectRequestedEvent event} — The {@link ServerDisconnectRequestedEvent} contains the
     * reason and an immutable snapshot of named player slots on the connection before the request.</li>
     * </ol>
     */
    public static final String SERVER_DISCONNECT_REQUESTED = "Avrix_ServerDisconnectRequested";

    /**
     * Published on the receiving side's packet processing thread. Ordinary packets are observed at handler entry,
     * before native checks and parsing. During client loading, the event is published only if the loading
     * handler consumes the packet; a packet deferred by that handler can still be observed on the ordinary path.
     * <ol>
     * <li>{@code PacketReceivedEvent event} — The {@link PacketReceivedEvent} contains the native packet type and
     * receiving side, a connection that may be {@code null} and is always {@code null} on the client, and a
     * subscription-specific reader over a read-only copy of the pre-handler bytes. The reader starts at the
     * original position and preserves the byte order. It does not share the game's cursor or backing buffer.</li>
     * </ol>
     */
    public static final String PACKET_RECEIVED = "Avrix_PacketReceived";

    // Moderation and chat

    /**
     * Published on the server game thread after a covered administrative kick requests disconnection of the
     * selected player's connection. Requests observed on another thread are delivered on a subsequent server tick.
     * The notification records the request, without waiting for connection cleanup.
     * <ol>
     * <li>{@code PlayerKickedEvent event} — The {@link PlayerKickedEvent} contains the selected username and an
     * immutable snapshot of named player slots on the connection before the request.</li>
     * </ol>
     */
    public static final String PLAYER_KICKED = "Avrix_PlayerKicked";

    /**
     * Published on the following server game tick after an Avrix API ban is applied or renewed by username,
     * SteamID, IP address, or account-linked IP, or after a vanilla manual server command or admin panel action
     * changes the primary target's username role, SteamID, IP, or account-linked IP ban. One event is published
     * per operation, not per linked account. Anti-cheat actions and extra kicks do not publish this event.
     * Independent sanctions may remain, and natural expiry is reported by
     * {@link #TEMPORARY_SANCTION_EXPIRED}.
     * <ol>
     * <li>{@code ModerationEvent event} — The {@link ModerationEvent} contains the target kind, normalized
     * identifier or opaque IP alias, and the optional expiry deadline, present when the Avrix API ban is
     * temporary.</li>
     * </ol>
     */
    public static final String PLAYER_BANNED = "Avrix_PlayerBanned";

    /**
     * Published on the following server game tick after a manual Avrix API unban, vanilla manual server command,
     * or admin panel action removes the primary target's username role, SteamID, IP, or account-linked IP ban.
     * One event is published per operation, not per linked account. Anti-cheat actions and extra kicks do not
     * publish this event. Independent sanctions may remain, and natural expiry is reported by
     * {@link #TEMPORARY_SANCTION_EXPIRED}.
     * <ol>
     * <li>{@code ModerationEvent event} — The {@link ModerationEvent} contains the target kind, normalized
     * identifier or opaque IP alias, and the optional expiry deadline, which on removal is the original expiry
     * of the temporary Avrix API sanction.</li>
     * </ol>
     */
    public static final String PLAYER_UNBANNED = "Avrix_PlayerUnbanned";

    /**
     * Published on the following server game tick after an API all-chat mute is applied or renewed by username.
     * Natural expiry is reported by {@link #TEMPORARY_SANCTION_EXPIRED}, and independent sanctions may remain.
     * <ol>
     * <li>{@code ModerationEvent event} — The {@link ModerationEvent} contains the {@code USERNAME} target
     * kind, normalized username, and the optional expiry deadline, present when the mute is temporary.</li>
     * </ol>
     */
    public static final String PLAYER_MUTED = "Avrix_PlayerMuted";

    /**
     * Published on the following server game tick after a manual API unmute removes an all-chat mute by
     * username. The shared connection may remain muted for other local players, independent sanctions may
     * remain, and natural expiry is reported by {@link #TEMPORARY_SANCTION_EXPIRED}.
     * <ol>
     * <li>{@code ModerationEvent event} — The {@link ModerationEvent} contains the {@code USERNAME} target
     * kind, normalized username, and the optional expiry deadline, which on removal is the original expiry of
     * the temporary mute.</li>
     * </ol>
     */
    public static final String PLAYER_UNMUTED = "Avrix_PlayerUnmuted";

    /**
     * Published on the server game thread once per tracked temporary sanction removed and persisted at or after
     * its deadline. Manual removals do not publish this event, and independent bans or mutes may still be active.
     * <ol>
     * <li>{@code TemporarySanctionExpired context} — The {@link TemporarySanctionExpired} contains the sanction
     * kind, normalized target identifier, stored expiry time and processing time. IP bans use an opaque
     * process-local alias and the payload omits the moderation reason.</li>
     * </ol>
     */
    public static final String TEMPORARY_SANCTION_EXPIRED = "Avrix_TemporarySanctionExpired";

    /**
     * Published on the dedicated server's routing caller thread after native player chat or server announcement
     * routing, outside the chat registry monitor. It does not confirm delivery, and command replies are excluded.
     * <ol>
     * <li>{@code ChatMessageRouted event} — The {@link ChatMessageRouted} contains the source, native channel,
     * author and processed text. For player chat, author and text are exposed only in general, say and shout;
     * both are {@code null} in other channels. Server announcements have a {@code null} author when no name
     * is supplied. The event does not identify a private conversation or its recipients.</li>
     * </ol>
     */
    public static final String CHAT_MESSAGE_ROUTED = "Avrix_ChatMessageRouted";

    // Permissions and roles

    /**
     * Published after an online player's effective role changes to a different role name.
     * <ol>
     * <li>{@code IsoPlayer player} — The affected online player, never {@code null}.</li>
     * <li>{@code Role previousRole} — The previous effective role, or {@code null} if none was set.</li>
     * <li>{@code Role newRole} — The role that was applied.</li>
     * <li>{@code PermissionEvents.PlayerRoleChange change} — The non-null {@link PermissionEvents.PlayerRoleChange}
     * contains source, reason, normalized identifier, previous and new role names, and persistence status.
     * The previous role name, actor, temporary expiry and fallback role may be {@code null}.</li>
     * </ol>
     */
    public static final String PLAYER_ROLE_ASSIGNED = "Avrix_PlayerRoleAssigned";

    /**
     * Published after a direct permission grant is added or changed by the API or YAML configuration.
     * <ol>
     * <li>{@code String identifier} — The player's username or SteamID64.</li>
     * <li>{@code String permissionNode} — The permission that was granted.</li>
     * <li>{@code Instant expiration} — The expiry time, or {@code null} for a permanent grant.</li>
     * <li>{@code PermissionEvents.PermissionChange change} — The non-null {@link PermissionEvents.PermissionChange}
     * contains source, reason, normalized identifier, the previous permission (or {@code null} for a new grant),
     * the current permission and persistence status.</li>
     * </ol>
     */
    public static final String PERMISSION_GRANTED = "Avrix_PermissionGranted";

    /**
     * Published after a direct permission grant is revoked, cleared, expires or is removed from YAML.
     * <ol>
     * <li>{@code String identifier} — The player's username or SteamID64.</li>
     * <li>{@code String permissionNode} — The permission that was removed.</li>
     * <li>{@code PermissionEvents.PermissionChange change} — The non-null {@link PermissionEvents.PermissionChange}
     * contains source, reason, normalized identifier, the previous permission when known, and persistence status.
     * The current permission is {@code null}.</li>
     * </ol>
     */
    public static final String PERMISSION_REVOKED = "Avrix_PermissionRevoked";

    /**
     * Published after a successful server role-registry operation changes the role definitions or default roles.
     * <ol>
     * <li>{@code PermissionEvents.RoleDefinitionsChange change} — The {@link PermissionEvents.RoleDefinitionsChange}
     * contains the source and reason, immutable snapshots of the added, updated and removed role names, and
     * persistence status. Any of the sets may be empty.</li>
     * </ol>
     */
    public static final String ROLE_DEFINITIONS_CHANGED = "Avrix_RoleDefinitionsChanged";

    // Commands

    /**
     * Published after an Avrix command, its aliases and its subcommands are registered.
     * <ol>
     * <li>{@code CommandDescriptor descriptor} — The {@link CommandDescriptor} contains the name, prefix, aliases,
     * descriptions, execution scope, required permissions and capabilities, cooldown and subcommand metadata.</li>
     * </ol>
     */
    public static final String COMMAND_REGISTERED = "Avrix_CommandRegistered";

    /**
     * Published after active command registration and its aliases are explicitly removed from Avrix's registry.
     * <ol>
     * <li>{@code CommandDescriptor descriptor} — The removed {@link CommandDescriptor} contains the name, prefix,
     * aliases, descriptions, scope, access requirements, cooldown and subcommand metadata.</li>
     * </ol>
     */
    public static final String COMMAND_UNREGISTERED = "Avrix_CommandUnregistered";

    /**
     * Published on the command dispatch thread, after validation and immediately before Avrix runs the handler.
     * This applies to both client and server command sources.
     * <ol>
     * <li>{@code CommandContext context} — The {@link CommandContext} contains the sender, source, optional player
     * and connection, raw input and parsed arguments.</li>
     * <li>{@code String commandPath} — The invocation trigger, including any resolved subcommand.</li>
     * </ol>
     */
    public static final String COMMAND_EXECUTE = "Avrix_CommandExecute";

    /**
     * Published on the command dispatch thread after an Avrix command or subcommand handler returns normally.
     * <ol>
     * <li>{@code CommandContext context} — The {@link CommandContext} contains the sender, source, optional player
     * and connection, raw input and parsed arguments.</li>
     * <li>{@code String commandPath} — The invocation trigger, including any resolved subcommand.</li>
     * <li>{@code String result} — The response, or Avrix's default success message if the handler returned
     * {@code null}.</li>
     * <li>{@code long elapsedMs} — The handler's elapsed execution time in milliseconds.</li>
     * </ol>
     */
    public static final String COMMAND_SUCCESS = "Avrix_CommandSuccess";

    /**
     * Published on the command dispatch thread after a syntax error, rejection or execution exception.
     * <ol>
     * <li>{@code CommandContext context} — The {@link CommandContext} contains the sender, source, optional player
     * and connection, raw input and parsed arguments. The argument list is empty for a syntax error.</li>
     * <li>{@code String commandPath} — The invocation trigger and resolved subcommand, or the trimmed input if
     * parsing failed.</li>
     * <li>{@code String reason} — The failure message returned to the caller.</li>
     * <li>{@code Throwable error} — The parsing or execution exception, or {@code null} for a scope,
     * authorization or cooldown rejection.</li>
     * </ol>
     */
    public static final String COMMAND_FAILURE = "Avrix_CommandFailure";

    // Plugin configuration, translations and Lua

    /**
     * Published on the reload caller's thread after a cached plugin configuration is successfully reloaded and
     * its new contents are available. Initial loads, failed reloads and configurations outside the
     * {@code ConfigManager} cache do not publish this event.
     * <ol>
     * <li>{@code String pluginId} — The identifier of the plugin that owns the configuration.</li>
     * <li>{@code String relativePath} — The file path relative to the plugin's configuration directory,
     * using {@code /} separators.</li>
     * </ol>
     */
    public static final String PLUGIN_CONFIG_RELOADED = "Avrix_PluginConfigReloaded";

    /**
     * Published after a successful native translation load reapplies the plugin catalogs, or after a
     * plugin catalog update changes the active translations. The event runs on the thread performing the update,
     * after the new translations are available.
     * <ol>
     * <li>{@code String language} — The active game language code, normalized to uppercase.</li>
     * </ol>
     */
    public static final String TRANSLATIONS_UPDATED = "Avrix_TranslationsUpdated";

    /**
     * Published on the Lua owner thread after queued script loads have been processed for a still-registered
     * environment, once per environment with a load outcome in the batch. Skipped requests are not counted.
     * <ol>
     * <li>{@code long generation} — The generation of the active game Lua state.</li>
     * <li>{@code String environmentName} — The shared or isolated environment that processed the requests.</li>
     * <li>{@code int succeeded} — The number of successful loads in the batch for this environment.</li>
     * <li>{@code int failed} — The number of failed loads in the batch for this environment.</li>
     * </ol>
     */
    public static final String LUA_SCRIPT_LOADS_FINISHED = "Avrix_LuaScriptLoadsFinished";

    // Client overlay

    /**
     * Published on the client render thread after the overlay receives its initial viewport or an available
     * overlay is retired.
     * <ol>
     * <li>{@code boolean available} — Whether this overlay generation is ready after the transition.</li>
     * <li>{@code OverlayAvailabilityReason reason} — The {@link OverlayAvailabilityReason} for the transition,
     * such as initialization, display recreation, failure or shutdown.</li>
     * <li>{@code long generation} — The overlay generation that became available or was retired.</li>
     * </ol>
     */
    public static final String OVERLAY_AVAILABILITY_CHANGED = "Avrix_OverlayAvailabilityChanged";

    /**
     * Published on the client render thread after a different, non-zero viewport is applied to an already
     * available overlay. Initial viewport setup and unchanged or zero dimensions do not publish a resize event.
     * <ol>
     * <li>{@code long generation} — The generation of the overlay that was resized.</li>
     * <li>{@code Viewport viewport} — The applied {@link Viewport}, with framebuffer and logical dimensions.</li>
     * </ol>
     */
    public static final String OVERLAY_RESIZED = "Avrix_OverlayResized";

    // Player and world state

    /**
     * Published on the thread executing the native kill operation, on the server or in single-player, after the
     * kill flag is first committed for a dead player character. Animals and remote multiplayer clients are excluded.
     * <ol>
     * <li>{@code IsoPlayer victim} — The player character whose death was committed.</li>
     * <li>{@code IsoGameCharacter killer} — The character supplied by the kill operation, or {@code null}
     * if it supplied none.</li>
     * </ol>
     */
    public static final String PLAYER_DEATH_ATTRIBUTED = "Avrix_PlayerDeathAttributed";

    /**
     * Published on the next dedicated server game tick after an observed safehouse is created, updated,
     * removed or expires. Operations that leave the observed state unchanged do not publish this event.
     * <ol>
     * <li>{@code SafehouseChange change} — The {@link SafehouseChange} contains the change kind and immutable
     * {@code previous} and {@code current} snapshots. {@code previous} is {@code null} for creation;
     * {@code current} is {@code null} for removal or expiry. The {@code actor} is the initiating username
     * or {@code null} if unknown.</li>
     * </ol>
     */
    public static final String SAFEHOUSE_CHANGED = "Avrix_SafehouseChanged";

    /**
     * Published on the next dedicated server game tick after an observed faction is created, updated or removed.
     * Operations that leave the observed state unchanged do not publish this event.
     * <ol>
     * <li>{@code FactionChange change} — The {@link FactionChange} contains the change kind and immutable
     * {@code previous} and {@code current} snapshots. {@code previous} is {@code null} for creation;
     * {@code current} is {@code null} for removal. The {@code actor} is the initiating username
     * or {@code null} if unknown.</li>
     * </ol>
     */
    public static final String FACTION_CHANGED = "Avrix_FactionChanged";

    /**
     * Published on the server transaction processing thread after a successful, observed item transfer,
     * once the native move leaves the item at its destination and it is no longer at the source. It covers
     * individual items in the ordinary Java transaction path.
     * <ol>
     * <li>{@code ItemTransferEvent event} — The {@link ItemTransferEvent} contains the player, item ID, nullable
     * full item type, and source and destination endpoints. Endpoint containers may be {@code null} for loose
     * items on the ground, and squares may be {@code null} if unavailable. Endpoint game objects are live
     * and intended for use during synchronous delivery.</li>
     * </ol>
     */
    public static final String ITEM_TRANSFERRED = "Avrix_ItemTransferred";

    /**
     * Published on the thread performing a runtime engine transition on the server or in single-player.
     * The vehicle must still be in the world and the state must have changed. The event follows native engine
     * listener notification or the native transition to idle when it supplies no reason.
     * <ol>
     * <li>{@code BaseVehicle vehicle} — The vehicle that owns the engine.</li>
     * <li>{@code BaseVehicle.engineStateTypes previous} — The engine state before the transition.</li>
     * <li>{@code BaseVehicle.engineStateTypes current} — The engine state after the transition.</li>
     * <li>{@code VehicleEngineStateChangeReason reason} — The native transition reason, or {@code null} if absent.</li>
     * </ol>
     */
    public static final String VEHICLE_ENGINE_STATE_CHANGED = "Avrix_VehicleEngineStateChanged";

    // Regions

    /**
     * Published on the next dedicated server game tick after a region is registered for a plugin.
     * Registering an equal definition again does not publish this event.
     * <ol>
     * <li>{@code PluginData owner} — The plugin that owns the region.</li>
     * <li>{@code Region region} — The registered region.</li>
     * </ol>
     */
    public static final String REGION_CREATED = "Avrix_RegionCreated";

    /**
     * Published on the next dedicated server game tick after a registered region is replaced with a
     * different definition. The world and the region identifier stay the same, so membership is kept
     * and listeners do not receive leave and enter events only because the definition changed.
     * <ol>
     * <li>{@code PluginData owner} — The plugin that owns the region.</li>
     * <li>{@code Region before} — The definition that was registered before the update.</li>
     * <li>{@code Region after} — The definition that replaced it.</li>
     * </ol>
     */
    public static final String REGION_CHANGED = "Avrix_RegionChanged";

    /**
     * Published on the next dedicated server game tick after a region is unregistered. Players that
     * were inside it are reported by leave events, which may be published in the same tick.
     * <ol>
     * <li>{@code PluginData owner} — The plugin that owned the region.</li>
     * <li>{@code Region region} — The removed definition.</li>
     * </ol>
     */
    public static final String REGION_REMOVED = "Avrix_RegionRemoved";

    /**
     * Published on the dedicated server game tick when an online player becomes a member of a region.
     * Membership is tracked by plugin, world and region identifier, so a region update does not produce
     * a new event for players that stay inside. Leave events for the player are published first.
     * <ol>
     * <li>{@code PluginData owner} — The plugin that owns the region.</li>
     * <li>{@code Region region} — The region that contains the player.</li>
     * <li>{@code IsoPlayer player} — The online player that entered the region.</li>
     * </ol>
     */
    public static final String REGION_ENTER = "Avrix_RegionEnter";

    /**
     * Published on the dedicated server game tick when an online player stops being a member of a region,
     * including a disconnect, a world change and a position that no longer is inside the region. Leave
     * events for the player are published before its enter events in the same tick.
     * <ol>
     * <li>{@code PluginData owner} — The plugin that owns the region.</li>
     * <li>{@code Region region} — The last known definition of the region that the player left.</li>
     * <li>{@code IsoPlayer player} — The player that left the region or disconnected.</li>
     * </ol>
     */
    public static final String REGION_LEAVE = "Avrix_RegionLeave";

    private AvrixEvents() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }
}

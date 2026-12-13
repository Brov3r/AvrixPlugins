-- ChatX: hides the vanilla ISChat interface in multiplayer while ChatX is ready to replace it.
-- Avrix runs this script after the game Lua files, so ISChat already exists.
-- The native instance, its tabs and its messages are preserved so vanilla can be restored at any time.

if not ISChat then
    return
end

local GAME_EVENTS = Events

-- A previous execution may still own overrides; restore it before capturing the vanilla functions again.
if type(ChatXRestoreVanillaChat) == "function" then
    local previousRestore = ChatXRestoreVanillaChat
    ChatXRestoreVanillaChat = nil
    previousRestore()
end

local vanillaCreateChat = ISChat.createChat
local vanillaToggle = ISChat.onToggleChatBox
local vanillaKeyKeep = ISChat.onKeyKeepPressed
local vanillaSwitchStream = ISChat.onSwitchStream

local disabled = false
local inputHandlersDetached = false
local instanceWasVisible = false

local onGameStart
local onTick
local restoreVanillaChat

local function noop()
end

local function isMultiplayerClient()
    return isClient and isClient()
end

local function isChatXReady()
    local check = ChatXIsReady
    return type(check) == "function" and check() == true
end

local function detach(event, handler)
    if event and handler and event.Remove then
        event.Remove(handler)
    end
end

local function attachInputHandlers()
    if not GAME_EVENTS then
        return
    end

    GAME_EVENTS.OnKeyPressed.Add(vanillaToggle)
    GAME_EVENTS.OnKeyKeepPressed.Add(vanillaKeyKeep)
    GAME_EVENTS.SwitchChatStream.Add(vanillaSwitchStream)
end

local function detachInputHandlers()
    if not GAME_EVENTS then
        return
    end

    -- These events are not being dispatched right now, so removing their handlers is safe.
    detach(GAME_EVENTS.OnKeyPressed, vanillaToggle)
    detach(GAME_EVENTS.OnKeyKeepPressed, vanillaKeyKeep)
    detach(GAME_EVENTS.SwitchChatStream, vanillaSwitchStream)
end

local function applyOverrides()
    ISChat.createChat = noop
    ISChat.onToggleChatBox = noop
    ISChat.onKeyKeepPressed = noop
    ISChat.onSwitchStream = noop
end

local function restoreVanillaFunctions()
    ISChat.createChat = vanillaCreateChat
    ISChat.onToggleChatBox = vanillaToggle
    ISChat.onKeyKeepPressed = vanillaKeyKeep
    ISChat.onSwitchStream = vanillaSwitchStream
end

local function disableVanillaChat(instance)
    disabled = true
    instanceWasVisible = instance:isVisible() == true
    detachInputHandlers()
    inputHandlersDetached = true
    applyOverrides()
    instance:setVisible(false)
    if type(instance.unfocus) == "function" then
        instance:unfocus()
    end
end

local function rehideVanillaChat(instance)
    if instance:isVisible() then
        instance:setVisible(false)
    end
end

restoreVanillaChat = function(detachOwnHandlers)
    if detachOwnHandlers and GAME_EVENTS then
        detach(GAME_EVENTS.OnGameStart, onGameStart)
        detach(GAME_EVENTS.OnTick, onTick)
    end
    if not disabled then
        return
    end

    disabled = false
    restoreVanillaFunctions()
    if inputHandlersDetached then
        attachInputHandlers()
        inputHandlersDetached = false
    end
    if instanceWasVisible and isMultiplayerClient() then
        local instance = ISChat.instance
        if instance then
            instance:setVisible(true)
        end
    end
    instanceWasVisible = false
end

onGameStart = function()
    if not isMultiplayerClient() or disabled then
        return
    end

    local instance = ISChat.instance
    if not instance or not isChatXReady() then
        return
    end

    disableVanillaChat(instance)
end

onTick = function()
    if not isMultiplayerClient() then
        if disabled then
            restoreVanillaChat(false)
        end
        return
    end

    local instance = ISChat.instance
    if not instance then
        if disabled then
            restoreVanillaChat(false)
        end
        return
    end

    if not disabled then
        if isChatXReady() then
            disableVanillaChat(instance)
        end
        return
    end

    if not isChatXReady() then
        restoreVanillaChat(false)
        return
    end

    rehideVanillaChat(instance)
end

-- Explicit restoration detaches this script's own handlers and is safe to call repeatedly.
ChatXRestoreVanillaChat = function()
    restoreVanillaChat(true)
end

if GAME_EVENTS then
    -- The vanilla OnGameStart, OnChatWindowInit, OnAddMessage and tab handlers stay registered.
    -- OnAddMessage keeps the native instance's message history and tabs current, so restoring the
    -- vanilla chat shows the existing conversation instead of an empty window.
    GAME_EVENTS.OnGameStart.Add(onGameStart)
    GAME_EVENTS.OnTick.Add(onTick)
end

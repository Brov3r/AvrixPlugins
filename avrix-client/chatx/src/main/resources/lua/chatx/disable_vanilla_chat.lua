-- ChatX: hides the vanilla ISChat interface in multiplayer while keeping ChatManager intact.
-- Avrix runs this script after the game Lua files, so ISChat already exists.
-- Vanilla has no chat window outside a client session, so single-player is left untouched.

if not ISChat then
    return
end

local GAME_EVENTS = Events
local TICK_INTERVAL = 30

local vanillaCreateChat = ISChat.createChat
local vanillaInitChat = ISChat.initChat
local vanillaAddLineInChat = ISChat.addLineInChat
local vanillaUnfocus = ISChat.unfocusEvent
local vanillaToggle = ISChat.onToggleChatBox
local vanillaKeyKeep = ISChat.onKeyKeepPressed
local vanillaTabAdded = ISChat.onTabAdded
local vanillaTabRemoved = ISChat.onTabRemoved
local vanillaSetDefaultTab = ISChat.onSetDefaultTab
local vanillaSwitchStream = ISChat.onSwitchStream
local vanillaOnTick = ISChat.ontick

local tickCounter = 0

local function noop()
end

local function isMultiplayerClient()
    return isClient and isClient()
end

local function detach(event, handler)
    if event and handler and event.Remove then
        pcall(function()
            event.Remove(handler)
        end)
    end
end

local function detachVanillaHandlers()
    if not GAME_EVENTS then
        return
    end

    detach(GAME_EVENTS.OnGameStart, vanillaCreateChat)
    detach(GAME_EVENTS.OnChatWindowInit, vanillaInitChat)
    detach(GAME_EVENTS.OnAddMessage, vanillaAddLineInChat)
    detach(GAME_EVENTS.OnMouseDown, vanillaUnfocus)
    detach(GAME_EVENTS.OnKeyPressed, vanillaToggle)
    detach(GAME_EVENTS.OnKeyKeepPressed, vanillaKeyKeep)
    detach(GAME_EVENTS.OnTabAdded, vanillaTabAdded)
    detach(GAME_EVENTS.OnSetDefaultTab, vanillaSetDefaultTab)
    detach(GAME_EVENTS.OnTabRemoved, vanillaTabRemoved)
    detach(GAME_EVENTS.SwitchChatStream, vanillaSwitchStream)
    detach(GAME_EVENTS.OnTick, vanillaOnTick)
end

local function attachVanillaHandlers()
    if not GAME_EVENTS then
        return
    end

    GAME_EVENTS.OnGameStart.Add(vanillaCreateChat)
    GAME_EVENTS.OnChatWindowInit.Add(vanillaInitChat)
    GAME_EVENTS.OnAddMessage.Add(vanillaAddLineInChat)
    GAME_EVENTS.OnMouseDown.Add(vanillaUnfocus)
    GAME_EVENTS.OnKeyPressed.Add(vanillaToggle)
    GAME_EVENTS.OnKeyKeepPressed.Add(vanillaKeyKeep)
    GAME_EVENTS.OnTabAdded.Add(vanillaTabAdded)
    GAME_EVENTS.OnSetDefaultTab.Add(vanillaSetDefaultTab)
    GAME_EVENTS.OnTabRemoved.Add(vanillaTabRemoved)
    GAME_EVENTS.SwitchChatStream.Add(vanillaSwitchStream)
    GAME_EVENTS.OnTick.Add(vanillaOnTick)
end

local function overrideVanillaFunctions()
    ISChat.createChat = noop
    ISChat.initChat = noop
    ISChat.addLineInChat = noop
    ISChat.onToggleChatBox = noop
    ISChat.onKeyKeepPressed = noop
    ISChat.onTabAdded = noop
    ISChat.onTabRemoved = noop
    ISChat.onSetDefaultTab = noop
    ISChat.onSwitchStream = noop
    ISChat.unfocusEvent = noop
    ISChat.ontick = noop
end

local function restoreVanillaFunctions()
    ISChat.createChat = vanillaCreateChat
    ISChat.initChat = vanillaInitChat
    ISChat.addLineInChat = vanillaAddLineInChat
    ISChat.onToggleChatBox = vanillaToggle
    ISChat.onKeyKeepPressed = vanillaKeyKeep
    ISChat.onTabAdded = vanillaTabAdded
    ISChat.onTabRemoved = vanillaTabRemoved
    ISChat.onSetDefaultTab = vanillaSetDefaultTab
    ISChat.onSwitchStream = vanillaSwitchStream
    ISChat.unfocusEvent = vanillaUnfocus
    ISChat.ontick = vanillaOnTick
end

local function hideVanillaChat()
    local instance = ISChat.instance
    if not instance then
        return
    end

    pcall(function()
        instance:setVisible(false)
    end)
    pcall(function()
        instance:removeFromUIManager()
    end)
end

local function ensureHiddenInstance()
    if not isMultiplayerClient() then
        return
    end

    if not ISChat.instance and vanillaCreateChat then
        pcall(vanillaCreateChat)
    end
    hideVanillaChat()
end

local function onGameStart()
    if not isMultiplayerClient() then
        return
    end

    detachVanillaHandlers()
    overrideVanillaFunctions()
    ensureHiddenInstance()
    hideVanillaChat()
end

local function onTick()
    if not isMultiplayerClient() then
        return
    end

    tickCounter = tickCounter + 1
    if tickCounter < TICK_INTERVAL then
        return
    end
    tickCounter = 0

    local instance = ISChat.instance
    if not instance then
        return
    end

    local visible = true
    pcall(function()
        visible = instance:isVisible()
    end)
    if visible then
        hideVanillaChat()
    end
end

local function restoreVanillaChat()
    if GAME_EVENTS then
        detach(GAME_EVENTS.OnGameStart, onGameStart)
        detach(GAME_EVENTS.OnTick, onTick)
    end
    restoreVanillaFunctions()
    attachVanillaHandlers()
end

-- Exposed so a future unload path can restore the vanilla interface explicitly.
ChatXRestoreVanillaChat = restoreVanillaChat

if GAME_EVENTS then
    GAME_EVENTS.OnGameStart.Add(onGameStart)
    GAME_EVENTS.OnTick.Add(onTick)
end

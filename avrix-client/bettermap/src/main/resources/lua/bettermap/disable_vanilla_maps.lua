-- BetterMap: forwards vanilla world map and minimap UI to BetterMap while it is ready.
-- Avrix runs this script after the game Lua files, so ISWorldMap and ISMiniMap already exist.
-- Vanilla instances, item map behavior and settings are preserved so vanilla can be restored at any time.

if not ISWorldMap or not ISMiniMap then
    return
end

local GAME_EVENTS = Events

-- A previous execution may still own overrides; restore it before capturing the vanilla functions again.
local previousRestore = BetterMapRestoreVanillaMaps
if type(previousRestore) == "function" then
    if BetterMapRestoreVanillaMaps == previousRestore then
        BetterMapRestoreVanillaMaps = nil
    end
    previousRestore()
end

local vanillaShowWorldMap = ISWorldMap.ShowWorldMap
local vanillaHideWorldMap = ISWorldMap.HideWorldMap
local vanillaToggleWorldMap = ISWorldMap.ToggleWorldMap
local vanillaToggleMiniMap = ISMiniMap.ToggleMiniMap
local vanillaFocusMiniMap = ISMiniMap.FocusMiniMap

local wrappersInstalled = false
local hiddenMiniMap = nil
local hiddenMiniWasVisible = false
local sawBetterMapReady = false

local onTick
local restoreVanillaMaps
local restoreCallback

local function isBetterMapReady()
    local check = BetterMapReady
    if type(check) ~= "function" then
        return false
    end
    local ok, ready = pcall(check)
    return ok and ready == true
end

local function hasGamepad()
    if JoypadState and JoypadState.players and JoypadState.players[1] then
        return true
    end
    local playerObj = getSpecificPlayer(0)
    return playerObj ~= nil and playerObj:getJoypadBind() ~= -1
end

local function isReadyLocally()
    return isBetterMapReady() and not hasGamepad()
end

local function handled(fn, ...)
    if not isReadyLocally() or type(fn) ~= "function" then
        return false
    end
    local ok, result = pcall(fn, ...)
    return ok and result == true
end

local function detach(event, handler)
    if event and handler and event.Remove then
        event.Remove(handler)
    end
end

local function isVanillaWorldMapVisible()
    return ISWorldMap_instance ~= nil and ISWorldMap_instance:isVisible() == true
end

local function showWorldMapWrapper(playerNum, centerX, centerY, zoom)
    if playerNum == 0 and handled(BetterMapShow, playerNum, centerX, centerY, zoom) then
        return
    end
    return vanillaShowWorldMap(playerNum, centerX, centerY, zoom)
end

local function hideWorldMapWrapper(playerNum, ...)
    if playerNum == 0 and handled(BetterMapHide) then
        return
    end
    if not ISWorldMap_instance then
        return
    end
    return vanillaHideWorldMap(playerNum, ...)
end

local function toggleWorldMapWrapper(playerNum, ...)
    if playerNum == 0 and handled(BetterMapHide) then
        return
    end
    return vanillaToggleWorldMap(playerNum, ...)
end

local function toggleMiniMapWrapper(playerNum, ...)
    if playerNum == 0 and handled(BetterMapMini, playerNum) then
        return
    end
    return vanillaToggleMiniMap(playerNum, ...)
end

local function focusMiniMapWrapper(playerNum, ...)
    if playerNum == 0 and handled(BetterMapFocusMini, playerNum) then
        return
    end
    return vanillaFocusMiniMap(playerNum, ...)
end

local function releaseMiniMapJoypadFocus(miniMap)
    local joypadData = JoypadState and JoypadState.players and JoypadState.players[1]
    if not joypadData then
        return
    end
    local focus = joypadData.focus
    local current = focus
    while current do
        if current == miniMap then
            if focus and focus.clearJoypadFocus then
                focus:clearJoypadFocus(joypadData)
            end
            setJoypadFocus(0, nil)
            return
        end
        current = current.parent
    end
end

local function hideVanillaMiniMap()
    local miniMap = getPlayerMiniMap(0)
    if not miniMap then
        return
    end
    if miniMap ~= hiddenMiniMap then
        hiddenMiniMap = miniMap
        hiddenMiniWasVisible = false
    end
    if not miniMap:isReallyVisible() then
        return
    end
    hiddenMiniWasVisible = true
    releaseMiniMapJoypadFocus(miniMap)
    miniMap:removeFromUIManager()
end

local function installWrappers()
    if wrappersInstalled then
        return
    end
    wrappersInstalled = true
    ISWorldMap.ShowWorldMap = showWorldMapWrapper
    ISWorldMap.HideWorldMap = hideWorldMapWrapper
    ISWorldMap.ToggleWorldMap = toggleWorldMapWrapper
    ISMiniMap.ToggleMiniMap = toggleMiniMapWrapper
    ISMiniMap.FocusMiniMap = focusMiniMapWrapper
    BetterMapOwnsMaps = true
end

local function restoreVanillaMiniMap()
    local miniMap = hiddenMiniMap
    local wasVisible = hiddenMiniWasVisible
    hiddenMiniMap = nil
    hiddenMiniWasVisible = false
    if not miniMap or not wasVisible then
        return
    end
    if getPlayerMiniMap(0) ~= miniMap then
        return
    end
    if not ISMiniMap.IsAllowed() then
        return
    end
    local playerObj = getSpecificPlayer(0)
    if not playerObj or playerObj:isDead() then
        return
    end
    if miniMap:isReallyVisible() then
        return
    end
    miniMap:addToUIManager()
end

restoreVanillaMaps = function(detachOwnHandlers)
    if detachOwnHandlers and GAME_EVENTS then
        detach(GAME_EVENTS.OnTickEvenPaused, onTick)
    end
    if wrappersInstalled then
        wrappersInstalled = false
        if ISWorldMap.ShowWorldMap == showWorldMapWrapper then
            ISWorldMap.ShowWorldMap = vanillaShowWorldMap
        end
        if ISWorldMap.HideWorldMap == hideWorldMapWrapper then
            ISWorldMap.HideWorldMap = vanillaHideWorldMap
        end
        if ISWorldMap.ToggleWorldMap == toggleWorldMapWrapper then
            ISWorldMap.ToggleWorldMap = vanillaToggleWorldMap
        end
        if ISMiniMap.ToggleMiniMap == toggleMiniMapWrapper then
            ISMiniMap.ToggleMiniMap = vanillaToggleMiniMap
        end
        if ISMiniMap.FocusMiniMap == focusMiniMapWrapper then
            ISMiniMap.FocusMiniMap = vanillaFocusMiniMap
        end
        BetterMapOwnsMaps = nil
    end
    restoreVanillaMiniMap()
end

restoreCallback = function()
    if BetterMapRestoreVanillaMaps == restoreCallback then
        BetterMapRestoreVanillaMaps = nil
    end
    restoreVanillaMaps(true)
end

onTick = function()
    if type(BetterMapReady) ~= "function" then
        if sawBetterMapReady then
            sawBetterMapReady = false
            restoreCallback()
        end
        return
    end
    sawBetterMapReady = true
    if not isReadyLocally() then
        if wrappersInstalled or hiddenMiniMap then
            restoreVanillaMaps(false)
        end
        return
    end
    if not wrappersInstalled then
        -- Never close a vanilla full map that was already open; wait until it closes.
        if isVanillaWorldMapVisible() then
            return
        end
        installWrappers()
    end
    hideVanillaMiniMap()
end

if GAME_EVENTS and GAME_EVENTS.OnTickEvenPaused then
    GAME_EVENTS.OnTickEvenPaused.Add(onTick)
    sawBetterMapReady = type(BetterMapReady) == "function"

    -- Explicit restoration detaches this script's own handler and is safe to call repeatedly.
    -- The Java live controller checks this global to confirm that the Lua wrapper was loaded.
    BetterMapRestoreVanillaMaps = restoreCallback
end

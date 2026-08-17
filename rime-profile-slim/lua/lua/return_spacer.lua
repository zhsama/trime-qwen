-- 回车上屏英文 raw input 时，按上下文补前导空格
-- 在 engine/processors 增加 - lua_processor@*return_spacer

local M = {}

local kAccepted = 1
local kNoop = 2

local function trim_right(text)
    return (text or ""):gsub("%s+$", "")
end

local function last_token_type(text)
    local s = trim_right(text)
    if s == "" then
        return nil
    end
    if s:match("[%a%d]$") then
        return "ascii_word"
    end
    if s:match("[\128-\255][\128-\191]*$") then
        return "non_ascii"
    end
    return "other"
end

local function is_ascii_raw_input(text)
    return text
        and text:find("[%a]")
        and not text:find("%s")
        and text:match("^[%w%p]+$")
end

function M.func(key, env)
    if key:release() then
        return kNoop
    end

    local key_repr = key:repr()
    if key_repr ~= "Return" and key_repr ~= "KP_Enter" then
        return kNoop
    end

    local engine = env.engine
    local context = engine.context
    if not context:is_composing() then
        return kNoop
    end

    local raw_input = context.input
    if not is_ascii_raw_input(raw_input) then
        return kNoop
    end

    local latest_text = context.commit_history:latest_text() or ""
    local prefix = ""
    if not latest_text:match("%s$") and last_token_type(latest_text) == "non_ascii" then
        prefix = " "
    end

    context:clear()
    engine:commit_text(prefix .. raw_input)
    return kAccepted
end

return M

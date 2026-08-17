-- 根据上下文在中英切换处补前导空格
-- 在 engine/filters 增加 - lua_filter@*context_spacer
--
-- 规则：
-- 1. 中文后选英文：给英文前补空格
-- 2. 英文后选中文：给中文前补空格
-- 3. 英文后选英文：交给 en_spacer 处理

local M = {}

local function trim_left(text)
    return (text or ""):gsub("^%s+", "")
end

local function trim_right(text)
    return (text or ""):gsub("%s+$", "")
end

local function first_token_type(text)
    local s = trim_left(text)
    if s == "" then
        return nil
    end
    if s:match("^[%a%d]") then
        return "ascii_word"
    end
    if s:match("^[\228-\233][\128-\191][\128-\191]") then
        return "cjk"
    end
    return "other"
end

local function last_token_type(text)
    local s = trim_right(text)
    if s == "" then
        return nil
    end
    if s:match("[%a%d]$") then
        return "ascii_word"
    end
    if s:match("[\228-\233][\128-\191][\128-\191]$") then
        return "cjk"
    end
    return "other"
end

function M.func(input, env)
    local latest_text = env.engine.context.commit_history:latest_text() or ""
    local prev_type = last_token_type(latest_text)

    for cand in input:iter() do
        local out_cand = cand
        local curr_type = first_token_type(cand.text)
        local need_space =
            (prev_type == "cjk" and curr_type == "ascii_word")
            or (prev_type == "ascii_word" and curr_type == "cjk")

        if need_space then
            out_cand = cand:to_shadow_candidate("context_spacer", " " .. cand.text, cand.comment)
        end
        yield(out_cand)
    end
end

return M

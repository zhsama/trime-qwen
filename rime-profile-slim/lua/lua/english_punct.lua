-- 英文输入场景下的首个标点：
-- 1. 正在输入英文候选时，先上屏英文，再创建一个待提交标点。
-- 2. 连续按同一个标点键时，只修改这个待提交标点，不追加新标点。
-- 3. 按其他键时提交当前标点，并让新键继续按正常流程处理。

local M = {}

local kNoop = 2

local punct_map = {
    comma = { ascii = ",", cn = "，" },
    period = { ascii = ".", cn = "。" },
    slash = { ascii = "/", cn = "／" },
    question = { ascii = "?", cn = "？" },
    semicolon = { ascii = ";", cn = "；" },
    colon = { ascii = ":", cn = "：" },
    quotedbl = { ascii = "\"", cn = "”" },
    backslash = { ascii = "\\", cn = "、" },
    bar = { ascii = "|", cn = "｜" },
    exclam = { ascii = "!", cn = "！" },
    at = { ascii = "@", cn = "＠" },
    numbersign = { ascii = "#", cn = "＃" },
    dollar = { ascii = "$", cn = "￥" },
    percent = { ascii = "%", cn = "％" },
    asciicircum = { ascii = "^", cn = "……" },
    ampersand = { ascii = "&", cn = "＆" },
    asterisk = { ascii = "*", cn = "＊" },
    parenleft = { ascii = "(", cn = "（" },
    parenright = { ascii = ")", cn = "）" },
    minus = { ascii = "-", cn = "－" },
    underscore = { ascii = "_", cn = "——" },
    plus = { ascii = "+", cn = "＋" },
    equal = { ascii = "=", cn = "＝" },
    bracketleft = { ascii = "[", cn = "【" },
    bracketright = { ascii = "]", cn = "】" },
    braceleft = { ascii = "{", cn = "「" },
    braceright = { ascii = "}", cn = "」" },
    less = { ascii = "<", cn = "《" },
    greater = { ascii = ">", cn = "》" },
    grave = { ascii = "`", cn = "·" },
    asciitilde = { ascii = "~", cn = "~" },
    [","] = { ascii = ",", cn = "，" },
    ["."] = { ascii = ".", cn = "。" },
    ["/"] = { ascii = "/", cn = "／" },
    ["?"] = { ascii = "?", cn = "？" },
    [";"] = { ascii = ";", cn = "；" },
    [":"] = { ascii = ":", cn = "：" },
    ["\""] = { ascii = "\"", cn = "”" },
    ["\\"] = { ascii = "\\", cn = "、" },
    ["|"] = { ascii = "|", cn = "｜" },
    ["!"] = { ascii = "!", cn = "！" },
    ["@"] = { ascii = "@", cn = "＠" },
    ["#"] = { ascii = "#", cn = "＃" },
    ["$"] = { ascii = "$", cn = "￥" },
    ["%"] = { ascii = "%", cn = "％" },
    ["^"] = { ascii = "^", cn = "……" },
    ["&"] = { ascii = "&", cn = "＆" },
    ["*"] = { ascii = "*", cn = "＊" },
    ["("] = { ascii = "(", cn = "（" },
    [")"] = { ascii = ")", cn = "）" },
    ["-"] = { ascii = "-", cn = "－" },
    ["_"] = { ascii = "_", cn = "——" },
    ["+"] = { ascii = "+", cn = "＋" },
    ["="] = { ascii = "=", cn = "＝" },
    ["["] = { ascii = "[", cn = "【" },
    ["]"] = { ascii = "]", cn = "】" },
    ["{"] = { ascii = "{", cn = "「" },
    ["}"] = { ascii = "}", cn = "」" },
    ["<"] = { ascii = "<", cn = "《" },
    [">"] = { ascii = ">", cn = "》" },
    ["`"] = { ascii = "`", cn = "·" },
    ["~"] = { ascii = "~", cn = "~" },
}

local function trim_right(text)
    return (text or ""):gsub("%s+$", "")
end

local function trim(text)
    return trim_right(text):gsub("^%s+", "")
end

local function ends_with_cjk(text)
    local s = trim_right(text)
    return s:match("[\228-\233][\128-\191][\128-\191]$") ~= nil
end

local function latest_is_english_word(text)
    local s = trim(text)
    return s:match("[%w]$") and s:find("%a") ~= nil and s:match("^[%w%p]+$") ~= nil
end

local function is_ascii_english_text(text)
    return text
        and text:find("%a") ~= nil
        and text:match("^[%w%p%s]+$") ~= nil
        and not text:match("^%s*$")
end

local function composing_english_text(context)
    local cand = context:get_selected_candidate()
    if cand and is_ascii_english_text(cand.text) then
        return cand.text
    end
    if cand then
        return nil
    end

    local raw_input = context.input
    if raw_input and raw_input:find("%a") and not raw_input:find("%s") and raw_input:match("^[%w%p]+$") then
        return raw_input
    end

    return nil
end

local function pending_code()
    return "zzepunct"
end

local function selected_pending_text(env)
    if not env.pending_punct then
        return nil
    end
    return env.pending_punct.ascii_next and env.pending_punct.ascii or env.pending_punct.cn
end

local function show_pending(env)
    env.engine.context:clear()
    _G.english_punct_pending_text = selected_pending_text(env)
    _G.english_punct_pending_punct = env.pending_punct
    env.engine.context:push_input(pending_code())
end

local function start_pending(env, key_repr, punct)
    env.punct_toggle_key = key_repr
    env.pending_punct = {
        ascii = punct.ascii,
        cn = punct.cn,
        ascii_next = true,
    }
    show_pending(env)
end

local function clear_toggle(env)
    env.punct_toggle_key = nil
    env.pending_punct = nil
    _G.english_punct_pending_text = nil
    _G.english_punct_pending_punct = nil
end

local function commit_pending(env)
    local text = selected_pending_text(env)
    if not text then
        return
    end
    env.engine.context:clear()
    env.engine:commit_text(text)
    clear_toggle(env)
end

function M.func(key, env)
    if key:release() then
        return kNoop
    end

    local key_repr = key:repr()
    local punct = punct_map[key_repr]

    if env.pending_punct and env.punct_toggle_key ~= key_repr then
        if key_repr == "BackSpace" or key_repr == "Escape" then
            env.engine.context:clear()
            clear_toggle(env)
            return 1
        end
        if key_repr == "space" or key_repr == "Return" or key_repr == "KP_Enter" then
            commit_pending(env)
            return 1
        end
        commit_pending(env)
        return kNoop
    end

    if not punct then
        return kNoop
    end

    if env.punct_toggle_key == key_repr then
        env.pending_punct.ascii_next = not env.pending_punct.ascii_next
        show_pending(env)
        return 1
    end

    local engine = env.engine
    local context = engine.context

    if context:is_composing() then
        local text = composing_english_text(context)
        if not text then
            return kNoop
        end

        local latest_text = context.commit_history:latest_text() or ""
        local prefix = ""
        if not latest_text:match("%s$") and ends_with_cjk(latest_text) then
            prefix = " "
        end

        context:clear()
        engine:commit_text(prefix .. text)
        start_pending(env, key_repr, punct)
        return 1
    end

    local latest_text = context.commit_history:latest_text() or ""
    if latest_is_english_word(latest_text) then
        start_pending(env, key_repr, punct)
        return 1
    end

    return kNoop
end

return M

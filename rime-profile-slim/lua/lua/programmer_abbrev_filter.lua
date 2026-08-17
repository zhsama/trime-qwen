-- Promote explicit programmer abbreviations for all-uppercase inputs.
-- In engine/filters, place before demote_short_english_filter.

local M = {}

local function split_texts(s)
    local texts = {}
    if s:find(" > ", 1, true) then
        for text in s:gmatch("[^>]+") do
            local trimmed = text:gsub("^%s+", ""):gsub("%s+$", "")
            if trimmed ~= "" then
                table.insert(texts, trimmed)
            end
        end
    else
        table.insert(texts, s)
    end
    return texts
end

function M.init(env)
    env.name_space = env.name_space:gsub("^*", "")
    env.abbrev_map = {}

    local list = env.engine.schema.config:get_list(env.name_space)
    local size = list and list.size or 0
    for i = 0, size - 1 do
        local line = list:get_value_at(i).value
        local code, texts = line:match("([^\t]+)\t(.+)")
        if code and texts then
            env.abbrev_map[code] = split_texts(texts)
        end
    end
end

function M.func(input, env)
    local code = env.engine.context.input or ""
    local wanted = env.abbrev_map and env.abbrev_map[code]

    if not wanted or code == "" then
        for cand in input:iter() do
            yield(cand)
        end
        return
    end

    local wanted_index = {}
    for idx, text in ipairs(wanted) do
        wanted_index[text] = idx
    end

    local promoted = {}
    local others = {}
    for cand in input:iter() do
        local idx = wanted_index[cand.text]
        if idx ~= nil and promoted[idx] == nil then
            promoted[idx] = cand
        else
            table.insert(others, cand)
        end
    end

    for _, cand in ipairs(promoted) do
        if cand ~= nil then
            yield(cand)
        end
    end
    for _, cand in ipairs(others) do
        yield(cand)
    end
end

return M

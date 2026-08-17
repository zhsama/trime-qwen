-- 短码时降低纯英文候选（不删除英文，只把它们挪到最后）
-- 适用场景：拼音短码（如 bo）中文候选很少，但英文补全很多导致翻页基本全是英文。

local M = {}

local function is_pure_english_word(text)
  -- 只匹配纯英文单词/专名（允许后续数字/._-'）
  -- 避免误伤中英混合（如「波特卡斯·D·艾斯」）
  return text ~= nil and text:match("^[A-Za-z][A-Za-z0-9%._%-']*$") ~= nil
end

function M.init(env)
  local config = env.engine.schema.config
  env.name_space = env.name_space:gsub("^*", "")

  M.max_code_length = config:get_int(env.name_space .. "/max_code_length")
  if not M.max_code_length or M.max_code_length <= 0 then
    M.max_code_length = 2
  end

  M.exempt_codes = {}
  local list = config:get_list(env.name_space .. "/exempt_codes")
  local size = list and list.size or 0
  for i = 0, size - 1 do
    local code = list:get_value_at(i).value
    if code and code ~= "" then
      M.exempt_codes[code] = true
    end
  end
end

function M.func(input, env)
  local context = env.engine.context

  -- 英文模式下别折腾
  if context:get_option("ascii_mode") then
    for cand in input:iter() do
      yield(cand)
    end
    return
  end

  local code = context.input or ""
  -- 只处理纯字母短码；全大写输入视为显式缩写信号，不在这里压后。
  if #code == 0 or #code > M.max_code_length or not code:match("^[A-Za-z]+$") then
    for cand in input:iter() do
      yield(cand)
    end
    return
  end

  if code:match("^[A-Z]+$") or M.exempt_codes[code] then
    for cand in input:iter() do
      yield(cand)
    end
    return
  end

  local english_cands = {}
  for cand in input:iter() do
    if is_pure_english_word(cand.text) then
      table.insert(english_cands, cand)
    else
      yield(cand)
    end
  end

  for _, cand in ipairs(english_cands) do
    yield(cand)
  end
end

return M

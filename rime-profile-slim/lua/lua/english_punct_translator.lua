local function english_punct_translator(input, seg, env)
    if input ~= "zzepunct" then
        return
    end

    local text = _G.english_punct_pending_text or ""

    if text ~= "" then
        yield(Candidate("english_punct", seg.start, seg._end, text, ""))
    end
end

return english_punct_translator

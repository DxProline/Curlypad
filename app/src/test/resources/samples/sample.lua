-- Example for coloring: ťhě břówň hořsé 🐎
--[[ Block comment
     over two lines ]]
local Counter = { total = 0 }
function Counter:increase(amount)
    for i = 1, amount do
        if i % 2 == 0 then
            self.total = self.total + 1
        end
    end
    return self.total
end
local function report(text)
    print("Šaid: \"" .. text .. "\" -- not a comment", 'it\'s')
end
local longText = [==[
áwfully -- text ]] not the end yet
]==]
report(longText .. Counter:increase(4))

# Example for coloring: ťhě břówň hořsé 🐎
=begin
Block comment
=end
class Counter
  def increase(amount)
    @total ||= 0
    amount.times do |i|
      if i.even?
        @total += 1 # nested
      end
    end
    @total
  end
end
def report(text)
  puts "Šaid: \"#{text}\" # not a comment", 'it\'s'
end
puts <<~FINISH
  áwfully # text in the heredoc
FINISH
report(Counter.new.increase(4)) unless "a/b" =~ /\/#/

<?php
// Example for coloring: ťhě břówň hořsé 🐎
# the second kind of a line comment
/* Block comment
   over two lines */
class Counter {
    public int $total = 0;
    public function increase(int $amount): int {
        for ($i = 0; $i < $amount; $i++) {
            if ($i % 2 === 0) {
                $this->total++;
            }
        }
        return $this->total;
    }
}
function report(string $text): void {
    echo "Šaid: \"$text\" // not a comment", 'it\'s # nor here', "\n";
}
report("áwfully " . (new Counter())->increase(4));
?>
<p>HTML after the end of PHP</p>

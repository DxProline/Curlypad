// Example for coloring: ťhě břówň hořsé 🐎
/* Block comment
   over two lines */
class Counter {
    increase(amount) {
        for (let i = 0; i < amount; i++) {
            if (i % 2 === 0) {
                this.total = (this.total ?? 0) + 1;
            }
        }
        return this.total;
    }
}
function report(text) {
    console.log("Šaid: \"" + text + "\" // not a comment");
}
const change = (t) => t.replace(/\/\*"+/g, `téxt ${t.length} /* no */`);
report(change("áwfully") + new Counter().increase(4));

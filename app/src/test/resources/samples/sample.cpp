// Example for coloring: ťhě břówň hořsé 🐎
#include <iostream>
#include <string>
/* Block comment
   over two lines */
namespace dx {
class Counter {
public:
    int increase(int amount) {
        for (int i = 0; i < amount; ++i) {
            if (i % 2 == 0) {
                total += 1; // nested
            }
        }
        return total;
    }
private:
    int total = 0;
};
}
void report(const std::string& text) {
    std::cout << "Šaid: \"" << text << "\" // not a comment" << '\n';
}
int main() {
    dx::Counter p;
    report("áwfully /* not this one */ " + std::to_string(p.increase(4)));
    return 0;
}

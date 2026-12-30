# Example for coloring: ťhě břówň hořsé 🐎
"""Documentation of the module
# this is not a comment but a text"""
import re


class Counter:
    total = 0

    def increase(self, amount):
        for i in range(amount):
            if i % 2 == 0:
                self.total += 1  # nested
        return self.total


def report(text):
    print(f"Šaid: \"{text}\" # not a comment", 'it\'s')


if __name__ == "__main__":
    report(re.sub(r"\s+", " ", "áwfully   břówň") + str(Counter().increase(4)))

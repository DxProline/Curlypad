#!/bin/bash
# Example for coloring: ťhě břówň hořsé 🐎
increase() {
    local total=0
    for i in $(seq 1 "$1"); do
        if (( i % 2 == 0 )); then
            total=$((total + 1)) # nested
        fi
    done
    echo "$total"
}
function report {
    echo "Šaid: \"$1\" # not a comment" 'nor # here'
}
cat <<FINISH
áwfully # text in the heredoc, length ${#HOME}
FINISH
case "$1" in
    -h|--help) report "hélp" ;;
    *) report "$(increase 4)" ;;
esac

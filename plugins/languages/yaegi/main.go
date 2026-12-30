//go:build js && wasm

// Curlypad: runs one Go program in the Yaegi interpreter. Standard input and output go through globalThis.fs.
package main

import (
	"errors"
	"fmt"
	"os"
	"reflect"
	"regexp"
	"strings"
	"syscall/js"

	"github.com/traefik/yaegi/interp"
	"github.com/traefik/yaegi/stdlib"
)

var place = regexp.MustCompile(`(?m)^(\d+:\d+: )`)

// What a panic(...) prints in Go.
func value(v any) string {
	switch x := v.(type) {
	case error:
		return x.Error()
	case fmt.Stringer:
		return x.String()
	case string:
		return x
	}
	return fmt.Sprintf("%T(%v)", v, v)
}

type exit int

func run(code string) (status int) {
	defer func() {
		if r := recover(); r != nil {
			if e, ok := r.(exit); ok {
				status = leave(e)
				return
			}
			fmt.Fprintln(os.Stderr, "panic:", value(r))
			status = 2
		}
	}()
	// Yaegi prints the places of a panic itself, "7:14: panic: main.main(...)". The name of the file is added here.
	notes := &named{}
	i := interp.New(interp.Options{Stdin: os.Stdin, Stdout: os.Stdout, Stderr: notes, Args: []string{"main"}})
	if err := i.Use(stdlib.Symbols); err != nil {
		fmt.Fprintln(os.Stderr, err)
		return 1
	}
	// Not the exit of the interpreter, which would only panic.
	_ = i.Use(interp.Exports{"os/os": {"Exit": reflect.ValueOf(func(c int) { panic(exit(c)) }), "Stderr": reflect.ValueOf(&os.Stderr).Elem()}})
	_, err := i.Eval(code)
	var p interp.Panic
	if errors.As(err, &p) {
		if e, ok := p.Value.(exit); ok {
			return leave(e)
		}
		os.Stderr.WriteString(notes.String())
		fmt.Fprintln(os.Stderr, "panic:", value(p.Value))
		return 2
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, place.ReplaceAllString(err.Error(), "main.go:$1"))
		return 1
	}
	return 0
}

func leave(e exit) int {
	if e != 0 {
		fmt.Fprintln(os.Stderr, "Exit code", int(e))
	}
	return int(e)
}

// The lines about a panic wait: os.Exit makes them too, and nobody wants to see them then.
type named struct{ strings.Builder }

func (n *named) Write(p []byte) (int, error) {
	text := string(p)
	if place.MatchString(text) && strings.Contains(text, ": panic: ") {
		n.Builder.WriteString(place.ReplaceAllString(text, "main.go:$1"))
	} else {
		os.Stderr.WriteString(text)
	}
	return len(p), nil
}

func main() {
	g := js.Global()
	code := g.Get("__goCode").String()
	g.Get("__goReady").Invoke()
	os.Exit(run(code))
}

globalThis.window ??= globalThis;
globalThis.document ??= { querySelector: () => null, querySelectorAll: () => [], createElement: () => ({}) };

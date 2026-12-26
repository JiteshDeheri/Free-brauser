Object.defineProperties(document.wrappedJSObject, { hidden: { value: false }, visibilityState: { value: "visible" } });
window.addEventListener("visibilitychange", e => e.stopImmediatePropagation(), true);

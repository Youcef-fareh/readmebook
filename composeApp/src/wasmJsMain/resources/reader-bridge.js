// Narrow JavaScript Reader Bridge for Web/Wasm (foliate-js & PDF.js integration point)
window.readestBridge = {
    engine: "foliate-js / pdf.js bridge",
    state: {
        lastCommand: null,
        lastPayload: null
    },
    dispatch(commandType, payload) {
        this.state.lastCommand = commandType;
        this.state.lastPayload = payload;
        if (commandType === "APPLY_SETTINGS") {
            const parts = String(payload || "").split(":");
            const isDark = parts[1] === "DARK";
            const invertPdf = parts[2] !== "false";
            const styleId = "readest-pdf-night-style";
            let styleEl = document.getElementById(styleId);
            if (isDark && invertPdf) {
                if (!styleEl) {
                    styleEl = document.createElement("style");
                    styleEl.id = styleId;
                    document.head.appendChild(styleEl);
                }
                styleEl.textContent = ".pdfViewer, .pdf-page-canvas, [data-readest-pdf] { filter: invert(0.94) hue-rotate(180deg) !important; background: #000000 !important; }";
            } else if (styleEl) {
                styleEl.remove();
            }
        }
        window.dispatchEvent(new CustomEvent("readest-bridge-command", {
            detail: { commandType, payload }
        }));
        return true;
    }
};

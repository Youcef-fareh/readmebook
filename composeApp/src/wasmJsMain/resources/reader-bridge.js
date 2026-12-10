// Narrow JavaScript Reader Bridge for Web/Wasm (foliate-js & PDF.js integration point)
window.readbookmeBridge = {
    engine: "foliate-js / pdf.js bridge",
    state: {
        lastCommand: null,
        lastPayload: null
    },
    logError(tag, message, detail) {
        const line = `[${Date.now()}] [ERROR] [${tag}] ${message}${detail ? `\n${detail}` : ""}`;
        try {
            const current = window.localStorage.getItem("readbookme_app_log") || "";
            window.localStorage.setItem(
                "readbookme_app_log",
                [...(current ? current.split("\n") : []), line].slice(-120).join("\n")
            );
        } catch (storageError) {
            console.error("[ReadBookMe] Could not persist application log", storageError, line);
        }
    },
    openPdfReader(base64, title, onClose) {
        const existing = document.getElementById("readbookme-pdf-reader");
        if (existing) existing.remove();
        const binary = atob(base64);
        const data = Uint8Array.from(binary, ch => ch.charCodeAt(0));
        const url = URL.createObjectURL(new Blob([data], { type: "application/pdf" }));
        const overlay = document.createElement("section");
        overlay.id = "readbookme-pdf-reader";
        Object.assign(overlay.style, {
            position: "fixed",
            inset: "0",
            zIndex: "2147483000",
            display: "flex",
            flexDirection: "column",
            background: "#202124"
        });

        const toolbar = document.createElement("div");
        Object.assign(toolbar.style, {
            height: "48px",
            flex: "0 0 48px",
            display: "flex",
            alignItems: "center",
            gap: "12px",
            padding: "0 16px",
            color: "#fff",
            font: "14px sans-serif"
        });
        const close = document.createElement("button");
        close.type = "button";
        close.textContent = "Back to ReadBookMe";
        close.setAttribute("aria-label", "Back to ReadBookMe");
        const label = document.createElement("span");
        label.textContent = title;
        label.style.overflow = "hidden";
        label.style.textOverflow = "ellipsis";
        label.style.whiteSpace = "nowrap";
        toolbar.append(close, label);

        const frame = document.createElement("iframe");
        frame.title = title;
        frame.src = url;
        Object.assign(frame.style, {
            border: "0",
            flex: "1 1 auto",
            width: "100%",
            background: "#fff"
        });
        const closeReader = () => {
            overlay.remove();
            URL.revokeObjectURL(url);
            document.removeEventListener("keydown", handleKeyDown);
            onClose();
        };
        const handleKeyDown = event => {
            if (event.key === "Escape") closeReader();
        };
        close.addEventListener("click", closeReader, { once: true });
        document.addEventListener("keydown", handleKeyDown);
        overlay.append(toolbar, frame);
        document.body.appendChild(overlay);
        return true;
    },
    dispatch(commandType, payload) {
        this.state.lastCommand = commandType;
        this.state.lastPayload = payload;
        if (commandType === "APPLY_SETTINGS") {
            const parts = String(payload || "").split(":");
            const isDark = parts[1] === "DARK";
            const invertPdf = parts[2] !== "false";
            const styleId = "readbookme-pdf-night-style";
            let styleEl = document.getElementById(styleId);
            if (isDark && invertPdf) {
                if (!styleEl) {
                    styleEl = document.createElement("style");
                    styleEl.id = styleId;
                    document.head.appendChild(styleEl);
                }
                styleEl.textContent = ".pdfViewer, .pdf-page-canvas, [data-readbookme-pdf] { filter: invert(0.94) hue-rotate(180deg) !important; background: #000000 !important; }";
            } else if (styleEl) {
                styleEl.remove();
            }
        }
        window.dispatchEvent(new CustomEvent("readbookme-bridge-command", {
            detail: { commandType, payload }
        }));
        return true;
    }
};

window.addEventListener("error", (event) => {
    window.readbookmeBridge.logError(
        "UncaughtException",
        event.message || "Unhandled browser error",
        event.error && event.error.stack
    );
});

window.addEventListener("unhandledrejection", (event) => {
    const reason = event.reason;
    window.readbookmeBridge.logError(
        "UnhandledRejection",
        reason && reason.message ? reason.message : String(reason),
        reason && reason.stack
    );
});

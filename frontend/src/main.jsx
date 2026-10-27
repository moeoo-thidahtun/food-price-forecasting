
/*
This imports only App.css through App.jsx,
so the Vite index.css does not affect the dashboard.
 */

import { StrictMode } from "react";
import { createRoot } from "react-dom/client";

import App from "./App";

createRoot(document.getElementById("root")).render(
    <StrictMode>
        <App />
    </StrictMode>,
);

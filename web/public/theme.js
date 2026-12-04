// Applies the stored Appearance choice (Accounts) before first paint. Same key as src/shell/theme.tsx.
try {
  var t = localStorage.getItem("qs.theme");
  if (t === "light" || t === "dark") document.documentElement.dataset.theme = t;
} catch {}

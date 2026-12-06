// Sets the colour theme before the first paint. A separate file because the page's
// content security policy allows no inline script. Keep in step with src/theme.ts.
(function () {
  var dark = true;
  try {
    var choice = localStorage.getItem("ff-theme");
    if (choice === "light") dark = false;
    else if (choice !== "dark") dark = window.matchMedia("(prefers-color-scheme: dark)").matches;
  } catch (e) {
    dark = true;
  }
  document.documentElement.setAttribute("data-bs-theme", dark ? "dark" : "light");
})();

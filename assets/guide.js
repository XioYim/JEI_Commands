(() => {
  const menuButton = document.querySelector("[data-menu]");
  const nav = document.querySelector("[data-nav]");

  if (menuButton && nav) {
    menuButton.addEventListener("click", () => {
      const open = nav.classList.toggle("open");
      menuButton.setAttribute("aria-expanded", String(open));
    });
  }

  const toc = document.querySelector("[data-toc]");
  if (toc) {
    const links = [...toc.querySelectorAll('a[href^="#"]')];
    const sections = links
      .map(link => document.querySelector(link.getAttribute("href")))
      .filter(Boolean);

    if (sections.length && "IntersectionObserver" in window) {
      const observer = new IntersectionObserver(entries => {
        const visible = entries
          .filter(entry => entry.isIntersecting)
          .sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top);
        if (!visible.length) return;
        const id = visible[0].target.id;
        links.forEach(link => {
          link.classList.toggle("active", link.getAttribute("href") === "#" + id);
        });
      }, { rootMargin: "-80px 0px -70% 0px", threshold: 0 });
      sections.forEach(section => observer.observe(section));
    }
  }
})();

/* i18n-switcher:start */
(() => {
  const defs = [
    ["zh-CN", "", "中文"],
    ["en", "en/", "English"],
    ["zh-Hant", "zh-tw/", "繁體中文"],
    ["ja", "ja/", "日本語"],
    ["ko", "ko/", "한국어"],
    ["ru", "ru/", "Русский"],
  ];
  // 当前语言目录与页面名：先剥掉语言前缀，剩下的目录就是站点根
  const langPattern = /^(.*)\/(?:en|zh-tw|ja|ko|ru)\/([^/]*)$/;
  const rootPattern = /^(.*\/)([^/]*)$/;
  const m = location.pathname.match(langPattern);
  let siteBase, page;
  if (m) {
    siteBase = m[1] + "/";
    page = m[2] || "index.html";
  } else {
    const r = location.pathname.match(rootPattern);
    siteBase = r ? r[1] : "https://xioyim.github.io/JEI_Commands/";
    page = (r && r[2]) || "index.html";
  }
  const bar = document.querySelector(".topbar-inner");
  if (!bar || bar.querySelector("[data-lang-switch]")) return;
  const select = document.createElement("select");
  select.className = "lang-switch";
  select.setAttribute("data-lang-switch", "");
  select.setAttribute("aria-label", "Language");
  const current = document.documentElement.lang || "zh-CN";
  for (const [code, , name] of defs) {
    const option = document.createElement("option");
    option.value = code;
    option.textContent = name;
    if (code === current) option.selected = true;
    select.appendChild(option);
  }
  select.addEventListener("change", () => {
    const def = defs.find(entry => entry[0] === select.value);
    if (def) location.href = siteBase + def[1] + page;
  });
  const badge = bar.querySelector(".lang-badge");
  if (badge) badge.remove();
  bar.appendChild(select);
})();
/* i18n-switcher:end */

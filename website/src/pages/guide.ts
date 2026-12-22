import "../styles/tokens.css";
import "../styles/layout.css";
import "../styles/subpages.css";

function initGuideToc(): void {
  const tocLinks = Array.from(document.querySelectorAll<HTMLAnchorElement>(".guide-toc a[href^='#']"));
  if (tocLinks.length === 0) return;

  const sections = tocLinks
    .map((link) => {
      const id = link.getAttribute("href")?.slice(1) || "";
      const el = id ? document.getElementById(id) : null;
      return el ? { id, el, link } : null;
    })
    .filter((item): item is { id: string; el: HTMLElement; link: HTMLAnchorElement } => item !== null);

  if (sections.length === 0 || !("IntersectionObserver" in window)) return;

  const setActive = (id: string) => {
    for (const item of sections) {
      item.link.classList.toggle("is-active", item.id === id);
    }
  };

  const observer = new IntersectionObserver(
    (entries) => {
      const visible = entries
        .filter((e) => e.isIntersecting)
        .sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top);
      if (visible[0]?.target.id) {
        setActive(visible[0].target.id);
      }
    },
    { rootMargin: "-90px 0px -58% 0px", threshold: 0.05 },
  );

  for (const item of sections) {
    observer.observe(item.el);
  }
}

initGuideToc();

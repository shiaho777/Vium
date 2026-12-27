function installReaderArticle(source, html) {
  const template = document.createElement('template');
  template.innerHTML = html;
  const content = new Set([
    'a', 'abbr', 'article', 'aside', 'b', 'bdi', 'bdo', 'blockquote', 'br',
    'caption', 'cite', 'code', 'col', 'colgroup', 'dd', 'del', 'details', 'dfn',
    'div', 'dl', 'dt', 'em', 'figcaption', 'figure', 'footer', 'h1', 'h2', 'h3',
    'h4', 'h5', 'h6', 'header', 'hr', 'i', 'img', 'ins', 'kbd', 'li', 'main',
    'mark', 'ol', 'p', 'pre', 'q', 'rp', 'rt', 'ruby', 's', 'samp', 'section',
    'small', 'span', 'strong', 'sub', 'summary', 'sup', 'table', 'tbody', 'td',
    'tfoot', 'th', 'thead', 'time', 'tr', 'u', 'ul', 'var', 'wbr',
  ]);
  const plain = new Set([
    'abbr', 'alt', 'colspan', 'datetime', 'height', 'lang', 'rowspan', 'scope',
    'start', 'title', 'value', 'width',
  ]);
  for (const node of template.content.querySelectorAll('*')) {
    if (node.namespaceURI !== 'http://www.w3.org/1999/xhtml' ||
        !content.has(node.localName)) {
      node.remove();
      continue;
    }
    for (const attr of Array.from(node.attributes)) {
      const {name, value} = attr;
      if (plain.has(name)) continue;
      if (name === 'dir' && ['auto', 'ltr', 'rtl'].includes(value)) continue;
      if (name === 'id') {
        node.id = 'reader-article-' + value;
        continue;
      }
      if (name === 'href' && node.localName === 'a' && value.startsWith('#')) {
        node.setAttribute(name, '#reader-article-' + value.slice(1));
        continue;
      }
      if ((name === 'href' && node.localName === 'a') ||
          (name === 'src' && node.localName === 'img')) {
        try {
          const url = new URL(value, source);
          if ((url.protocol === 'http:' || url.protocol === 'https:') &&
              !url.username && !url.password && url.hostname !== 'reader.vium.invalid') {
            node.setAttribute(name, url.href);
            continue;
          }
        } catch (e) {
        }
        if (name === 'src' && /^data:image\/(?:png|jpeg|gif|webp|avif);base64,/i.test(value)) {
          continue;
        }
      }
      node.removeAttribute(name);
    }
  }
  addToPage(template.innerHTML);
}

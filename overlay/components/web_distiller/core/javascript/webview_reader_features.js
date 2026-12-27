(() => {
  const head = document.head;
  const body = document.body;
  if (!head || !body) return null;
  const viewport = head.querySelector('meta[name="viewport" i]');
  const mobile = !!viewport && /(?:^|[,;])\s*width\s*=\s*device-width\b/i.test(viewport.content);
  const openGraph = Array.from(head.children).some(element =>
      element.localName === 'meta' &&
      (element.getAttribute('name') === 'og:type' ||
       element.getAttribute('property') === 'og:type') &&
      element.content.toLowerCase() === 'article');
  const unlikely = /banner|combx|comment|community|disqus|extra|foot|header|menu|related|remark|rss|share|shoutbox|sidebar|skyscraper|sponsor|ad-break|agegate|pagination|pager|popup/i;
  const likely = /and|article|body|column|main|shadow/i;
  const namespace = body.namespaceURI;
  let score = 0;
  let sqrtScore = 0;
  let linearScore = 0;
  for (const paragraph of body.querySelectorAll('p,pre')) {
    if (paragraph.namespaceURI !== namespace || paragraph.closest('li')) continue;
    if (score >= 175.954539583 && sqrtScore >= 189.73665961 && linearScore >= 6000) break;
    const style = getComputedStyle(paragraph);
    if (style.display === 'none' || style.visibility === 'hidden' || +style.opacity === 0) continue;
    const context = paragraph.getAttribute('class') + ' ' + paragraph.id;
    if (unlikely.test(context) && !likely.test(context)) continue;
    const length = Math.min(1000, paragraph.textContent.length);
    if (length >= 140) score = Math.min(175.954539583, score + Math.sqrt(length - 140));
    sqrtScore = Math.min(189.73665961, sqrtScore + Math.sqrt(length));
    linearScore = Math.min(6000, linearScore + length);
  }
  return [openGraph, mobile, body.querySelectorAll('*').length,
          body.getElementsByTagNameNS(namespace, 'a').length,
          body.getElementsByTagNameNS(namespace, 'form').length, score, sqrtScore, linearScore];
})()

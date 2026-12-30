import argparse
import email
import re
import urllib.parse
from pathlib import Path

AGENTS = {
    'webview': '; wv)',
    'gecko': 'Gecko/162',
    'chromium': 'Cefrium/1.',
    'webkit': 'AppleWebKit/605',
    'servo': 'Servo/0.9.',
}


def check(condition, reason):
    if not condition:
        raise ValueError(reason)


def documents(pdf, archive, name):
    import pymupdf
    with pymupdf.open(pdf) as doc:
        text = ' '.join(p.get_text() for p in doc)
        images = sum(len(p.get_images()) for p in doc)
        pages = len(doc)
    message = email.message_from_bytes(archive.read_bytes())
    part = next(p for p in message.walk() if p.get_content_type() == 'text/html')
    html = part.get_payload(decode=True).decode('utf-8')
    url = message['Snapshot-Content-Location']
    check(url and urllib.parse.urlsplit(url).path == '/read/' + name, 'archive URL')
    for value in [html, text]:
        check('Vium ' + name in value and 'The garden opens' in value, 'title or body')
        check('Last line ' + name in value, 'last line')
        check('secret-test-value' not in value, 'form content')
    check('<script' not in html.lower() and '<input' not in html.lower(), 'active content')
    check('data:image/' in html and images > 0, 'canvas')
    return dict(pages=pages, characters=len(text), images=images, html=len(html))


def media(lines, name, engine):
    events = []
    agents = []
    current = False
    for line in lines:
        if line.startswith('/media/'):
            current = line.startswith('/media/' + name + ' ')
            if current:
                agents.append(line)
                events.clear()
        if not current:
            continue
        found = re.search(r'"GET /events\?(\S+) HTTP', line)
        if found:
            events.append(urllib.parse.unquote(found[1]).split())
    check(agents and AGENTS[engine] in agents[-1], 'unexpected user agent')
    check(all(e[0] != 'error' for e in events), 'playback error')
    position = 0
    times = []
    for action, paused, full in [('playing',False,False), ('pause',True,False),
                                 ('seeked',True,False), ('playing',False,False),
                                 ('fullscreen',False,True), ('fullscreen',False,False)]:
        while position < len(events):
            event = events[position]
            position += 1
            if event[0] != action or len(event) < 6:
                continue
            if event[3:5] != [str(paused).lower(), str(full).lower()]:
                continue
            check(int(event[2]) > 0, 'empty video frame')
            times.append(float(event[1]))
            break
        else:
            raise ValueError('missing media event ' + action)
    check(times[1] > times[0] and abs(times[2]-5) < .5, 'pause or seek')
    check(times[5] > times[4] > times[3], 'fullscreen playback')
    return times


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('engine', choices=AGENTS)
    parser.add_argument('name')
    parser.add_argument('--log', type=Path, required=True)
    parser.add_argument('--pdf', type=Path, required=True)
    parser.add_argument('--archive', type=Path, required=True)
    args = parser.parse_args()
    print(documents(args.pdf, args.archive, args.name))
    print(media(args.log.read_text().splitlines(), args.name, args.engine))


if __name__ == '__main__':
    main()

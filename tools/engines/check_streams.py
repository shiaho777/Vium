import argparse
import base64
import email
import io
import re
from pathlib import Path

from PIL import Image, ImageChops, ImageStat

from check_tools import check


def archive(path, assets, offline):
    message = email.message_from_bytes(path.read_bytes())
    html = next(part for part in message.walk() if part.get_content_type() == 'text/html').get_payload(decode=True)
    check(b'Vium ' + path.stem.encode() in html, 'missing article')
    if b'/member/' in path.read_bytes()[:1024]:
        for value in (b'Loaded after login',b'Shadow panel',b'Private frame',b'Expanded entry',b'<details open'):
            check(value in html, 'missing dynamic content ' + value.decode())
        for value in (b'session-test-value',b'fixture-only',b'ViumMember',b'<iframe',b'active</script>'):
            check(value not in html, 'private state or executable content retained')
    else:
        check(b'The botanists' in html, 'missing article body')
    for blocked in (b'secret-test-value', b'<input', b'<script', b'vium-asset-', b'127.0.0.1:8812'):
        check(blocked not in html, 'sensitive data, active content or unresolved resource')
    for css in (b'background-image', b'data:text/css;base64,'):
        check(css in html, 'incomplete CSS')
    pictures = re.findall(rb'data:image/png;base64,([A-Za-z0-9+/=]+)', html)
    if (assets / 'sample.ttf').is_file():
        check(base64.b64encode((assets / 'sample.ttf').read_bytes()) in html, 'missing embedded font')
    embedded = []
    for data in pictures:
        with Image.open(io.BytesIO(base64.b64decode(data, validate=True))) as im:
            embedded.append(im.convert('RGB'))
    with Image.open(offline) as screenshot:
        colors = screenshot.convert('RGB').getcolors(1000000)
    check(any(count > 1000 and rgb == (229, 251, 255) for count, rgb in colors),
          'imported background color not displayed')
    for name in ('garden', 'picture'):
        with Image.open(assets / (name + '.png')) as original:
            rgb = original.convert('RGB')
            check(any(p.size == rgb.size and not ImageChops.difference(rgb, p).getbbox()
                      for p in embedded), name + ' pixels missing')
            color = rgb.getpixel((0, 0))
            check(any(count > 400 and all(abs(x-y) < 8 for x, y in zip(c, color))
                      for count, c in colors), name + ' not displayed')
    print(path.name, 'embedded and displayed', len(embedded), 'images')


def frames(paths):
    previous = None
    for path in paths:
        with Image.open(path) as image:
            w, h = image.size
            frame = image.convert('RGB').crop((int(w*.05), int(h*.078), int(w*.84), int(h*.225)))
        spread = ImageStat.Stat(frame).stddev
        check(min(spread) > 30, f'blank or corrupt frame {path.name}: {spread}')
        if previous:
            delta = ImageStat.Stat(ImageChops.difference(previous, frame)).mean
            check(max(delta) > 1, f'frozen video in {path.name}')
        previous = frame
    print('validated', len(paths), 'different frames')


def playback(path, mode):
    data = path.read_text()
    if mode in ('dash-plain', 'dash-keys'):
        protected = mode == 'dash-keys'
        events = [line[5:].split() for line in data.splitlines() if line.startswith('/log?')]
        names = [e[0] for e in events]
        check(not any(n.startswith(('error', 'dash-error', 'promise')) for n in names), 'player error')
        check('initialized' in names and 'playing' in names and 'ended' in names, 'incomplete DASH playback')
        check(('encrypted' in names) == protected, 'unexpected encryption state')
        check(names.count('seeked') < 4, 'repeated end-of-stream seeks')
        prefix = 'video' if protected else 'clear'
        check(all(f'/{prefix}-{i}.m4s' in data for i in range(1, 9)), 'missing media segments')
        end = events[names.index('ended')]
        check(abs(float(end[1])-16) < .1 and int(end[2]) == 320 and int(end[3]) == 240, 'incomplete video')
        check(any(1 < float(e[1]) < 15 and 0 < int(e[3]) < 240 for e in events if e[0] == 'time'),
              'no intermediate playback')
        print(mode, end[1], end[3], 'frames')
        return
    events = [e.split() for e in re.findall('/events/' + mode + r'\?([^\n]+)', data)]
    names = [e[0] for e in events]
    if mode in ('mse', 'eme', 'deny-keys', 'widevine'):
        check('api-function-function' in names and 'open' in names, 'missing media source')
        check('appended-1' in names, 'no contiguous buffer')
        check(not any(n.startswith(('exception', 'start-', 'rejected', 'error')) for n in names),
              'media extension failed')
        if mode != 'mse':
            for step in ['access', 'keys', 'encrypted', 'message']:
                check(step in names, 'missing ' + step)
        if mode == 'deny-keys':
            check('license-403' in names and 'closed' in names and 'playing' not in names,
                  'refused session was not closed')
            check(all(e[4] == '0' and float(e[1]) == 0 for e in events), 'frames before authorization')
            print('denied key session closed at zero frames')
            return
        if mode != 'mse':
            check({'license-200', 'status-usable', 'usable'} <= set(names), 'no usable license')
        check('playing' in names and 'ended' in names, 'playback did not finish')
        end = events[names.index('ended')]
        check(int(end[2]) > 0 and int(end[4]) > 100, 'no video output')
        check(abs(float(end[1]) - (60 if mode == 'widevine' else 16)) < .25, 'incorrect duration')
        check(any(0 < float(e[1]) < float(end[1]) and 0 < int(e[4]) < int(end[4])
                  for e in events if e[0] == 'time'), 'missing intermediate frames')
        print(mode, end[1], end[4], 'frames')
        return
    if mode == 'reject':
        check('/denied refused' in data and 'error' in names and 'playing' not in names,
              'unauthorized playback or missing error')
        check('Protected video started' not in path.with_suffix('.log').read_text(), 'decoded without license')
        print('license rejection reached the page')
        return
    check('playing' in names and 'loadedmetadata' in names and 'error' not in names, 'media state')
    times = [float(e[1]) for e in events if e[0] == 'progress' and int(e[3]) > 0]
    check(len(times) >= 2 and times[-1] > times[0], 'missing progress')
    if mode == 'large':
        before = data.split('/events/large?playing')[0]
        intervals = [(int(a), int(b)) for a, b in re.findall(r'/large.mp4 bytes=(\d+)-(\d+)', before)]
        check(intervals and sum(b-a+1 for a, b in intervals) < 128 * 1024**2, 'did not stream')
        starts = [int(a) for a in re.findall(r'/large.mp4 bytes=(\d+)-', data)]
        check(max(starts) > 128 * 1024**2 and 'seeked' in names and 'pause' in names, 'missing large seek')
        check(times[-1] > float(events[names.index('seeked')][1]), 'no progress after seek')
    if mode == 'live':
        ids = set(re.findall(r'/segment-(\d+)\.ts', data))
        check(len(ids) > 6 and data.count('/live.m3u8') > 2, 'playlist did not roll')
        check('Infinity' in data and times[-1] - times[0] > 6, 'live clock did not advance')
        check(all(b >= a - .1 for a, b in zip(times, times[1:])), 'live clock went backwards')
    if mode == 'drm':
        check('/license authorized' in data and 'ended' in names, 'DRM playback incomplete')
        end = events[names.index('ended')]
        check(end[1] == end[2] == '16.00' and end[4] == 'true', 'incorrect end state')
        check('Protected video started' in path.with_suffix('.log').read_text(), 'missing protected output')
    print(mode, times[0], times[-1])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--mode', choices=['large', 'live', 'drm', 'reject', 'sequential', 'mse', 'eme',
                                           'deny-keys', 'widevine', 'dash-plain', 'dash-keys'])
    parser.add_argument('--log', type=Path)
    parser.add_argument('--frames', type=Path, nargs='+')
    parser.add_argument('--archive', type=Path)
    parser.add_argument('--assets', type=Path)
    parser.add_argument('--offline', type=Path)
    args = parser.parse_args()
    if args.archive:
        archive(args.archive, args.assets, args.offline)
    if args.mode:
        playback(args.log, args.mode)
    if args.frames:
        frames(args.frames)
    if not any((args.archive, args.mode, args.frames)):
        parser.error('select an archive, playback mode or frames')


if __name__ == '__main__':
    main()

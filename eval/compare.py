"""Summarize paired inference trials. Python 3.9+, no dependencies."""
import csv
import math
import statistics
import sys
from collections import Counter, defaultdict

TIERS = ('phone', 'edge', 'cloud')
HEADER = 'image_id,repeat,tier,truth,prediction,bytes_sent,mbps,rtt_ms,expected_compute_ms,inference_ms,total_ms,deadline_ms'.split(',')


def number(row, field):
    value = float(row[field])
    if not math.isfinite(value) or value < 0:
        raise ValueError(f'Invalid {field}')
    return value


def compare(rows):
    groups = defaultdict(list)
    pairs = defaultdict(set)
    truths = {}
    for row in rows:
        if any(row.get(k) is None or not str(row[k]).strip() for k in HEADER):
            raise ValueError('Missing column or value')
        tier = row['tier']
        key = row['image_id'], row['repeat']
        if tier not in TIERS or tier in pairs[key]:
            raise ValueError(f'Unknown or duplicate tier for {key}')
        pairs[key].add(tier)
        if truths.setdefault(key[0], row['truth']) != row['truth']:
            raise ValueError('Ground truth changed for the same image')
        size, rate, rtt, expected, inference, total, deadline = (
            number(row, k) for k in HEADER[5:])
        if not size.is_integer() or inference > total or deadline == 0:
            raise ValueError('Check byte count, timing and deadline')
        if tier == 'phone':
            if size or rtt or rate:
                raise ValueError('Local inference must have zero network inputs')
            transfer = 0
        else:
            if not rate or not size:
                raise ValueError('Remote inference requires positive bandwidth and payload')
            transfer = size * 8 / (1000 * rate) + rtt
        groups[tier].append((total, inference, total-inference, size,
                             row['truth'] == row['prediction'], total > deadline,
                             abs(total - expected - transfer)))
    if not pairs or any(len(v) != 3 for v in pairs.values()):
        raise ValueError('Need a phone, edge and cloud measurement for each image and repeat')
    yield ['tier', 'n', 'median_ms', 'p95_ms', 'mean_infer_ms', 'mean_overhead_ms',
           'mean_bytes', 'top1_pct', 'late_pct', 'prediction_mae_ms']
    for tier in TIERS:
        total, infer, overhead, size, correct, late, error = zip(*groups[tier])
        avg = statistics.mean
        values = [statistics.median(total), sorted(total)[math.ceil(.95*len(total))-1],
                  avg(infer), avg(overhead), avg(size), 100*avg(correct), 100*avg(late), avg(error)]
        yield [tier, len(total), *(round(x, 3) for x in values)]


def matched(rows):
    """Keep complete, labelled manual trials from one capture and deadline."""
    groups = defaultdict(list)
    excluded = Counter()
    for row in rows:
        requested = row['requested']
        if row['outcome'] != 'ok':
            excluded[row['outcome']] += 1
        elif row['forwarded_by']:
            excluded['forwarded'] += 1
        elif requested == 'auto':
            excluded['auto'] += 1
        elif requested != row['tier'] or requested != row['selected'] or row['model'] == 'stub':
            excluded['other_route'] += 1
        elif row['truth'] == 'unknown':
            excluded['unlabelled'] += 1
        else:
            key = row['image_id'], row['repeat'], row['deadline_ms'], row['device'], row['jpeg_bytes']
            groups[key].append(row)
    paired = []
    for group in groups.values():
        if len(group) == 3 and {row['tier'] for row in group} == set(TIERS):
            paired.extend(group)
        else:
            excluded['unmatched'] += len(group)
    return paired, excluded


if __name__ == '__main__':
    with open(sys.argv[1], newline='', encoding='utf-8-sig') as source:
        rows, exclusions = matched(csv.DictReader(source))
    print('Excluded rows', dict(exclusions), file=sys.stderr)
    if not rows:
        sys.exit('No complete labelled manual phone, edge and cloud repeats.')
    if len({r['device'] for r in rows}) > 1:
        sys.exit('Separate emulator and physical device runs before comparing.')
    csv.writer(sys.stdout).writerows(compare(rows))

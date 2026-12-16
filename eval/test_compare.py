import unittest
from compare import compare, HEADER

def trials():
    for tier, network, total in [('phone',(0,0,0),60), ('edge',(10000,8,2),32), ('cloud',(10000,8,40),70)]:
        yield dict(zip(HEADER, ('a', '1', tier, 'pothole', 'pothole', *network,20,20,total,60)))

class Comparison(unittest.TestCase):
    def test_times(self):
        _, phone, edge, cloud = compare(trials())
        self.assertEqual(phone[8], 0)
        self.assertEqual(edge[2:], [32,32,20,12,10000,100,0,0])
        self.assertEqual(cloud[8:], [100,0])

    def test_integrity(self):
        a,b,c = trials()
        for bad in ([], [a,b], [a,b,c,a], [a,b,dict(c,truth='crack')],
                    [a,b,dict(c,mbps=0)], [a,b,dict(c,total_ms='nan')]):
            with self.assertRaises(ValueError):
                list(compare(bad))

    def test_tail_and_accuracy(self):
        rows = [dict(t, repeat=str(i), total_ms=100+i,
                     prediction='crack' if i%2 else 'pothole')
                for i in range(20) for t in trials()]
        phone = list(compare(rows))[1]
        self.assertEqual(phone[2:4], [109.5,118])
        self.assertEqual(phone[7],50)

    def test_export_filter(self):
        from compare import matched
        valid = [dict(t, requested=t['tier'], selected=t['tier'], outcome='ok',
                      forwarded_by='', device='emulator', jpeg_bytes='10000',
                      model='detector') for t in trials()]
        a, b, c = valid
        paired, skipped = matched(valid + [
            dict(a, requested='auto'), dict(b, outcome='fallback_503'),
            dict(b, forwarded_by='edge', tier='cloud'), dict(c, truth='unknown'),
            dict(a, repeat='2'), dict(b, repeat='2', deadline_ms='100'), dict(c, repeat='2')])
        self.assertEqual(paired, valid)
        self.assertEqual(skipped, dict(auto=1, fallback_503=1, forwarded=1, unlabelled=1, unmatched=3))

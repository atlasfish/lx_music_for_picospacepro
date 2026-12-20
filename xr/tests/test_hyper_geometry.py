"""Read the packaged unlit GLBs directly, without invoking the asset generators."""
import json
import math
from pathlib import Path
import struct
import unittest


ASSETS = Path(__file__).resolve().parents[2] / 'android/app/src/main/assets/space'


def mesh(name):
    data = (ASSETS / (name + '.glb')).read_bytes()
    size, = struct.unpack_from('<I', data, 12)
    doc = json.loads(data[20:20+size])
    assert doc['materials'][0].get('alphaMode', 'OPAQUE') == 'OPAQUE'
    assert doc['materials'][0]['doubleSided']
    def vectors(index):
        view = doc['bufferViews'][index]
        start = 28 + size + view['byteOffset']
        return list(struct.iter_unpack('<3f', data[start:start+view['byteLength']]))
    return vectors(0), vectors(2), doc['accessors'][3]['count']//3


class HyperGeometry(unittest.TestCase):
    def test_tunnel_has_matching_edges_and_room_for_recycling(self):
        positions, colors, triangles = mesh('lanes')
        def edge(z):
            return sorted((x, y, c) for (x, y, depth), c in zip(positions, colors) if depth == z)
        self.assertEqual(len(edge(26)), 48)
        self.assertEqual(edge(-26), edge(26))
        self.assertLess(triangles*3, 24000)
        sky, _, _ = mesh('nebula')
        far = max(abs(z) for _, _, z in sky)
        self.assertLess(far, 52)
        # Include the maximum beat displacement and the ring mesh thickness.
        wave, _, _ = mesh('wave')
        margin = .63 + max(abs(z) for _, _, z in wave)
        self.assertLess(-27 - 36 + margin, -far)
        self.assertGreater(45.6 - 27 + 36 - margin, far)

    def test_wider_tracks_and_dim_secondary_ring(self):
        points, _, _ = mesh('lanes')
        # Width before perspective foreshortening. Check both ends of each strand.
        for z in (-26,26):
            edge = [p for p in points if p[2] == z]
            for a,b in zip(edge[::2],edge[1::2]):
                self.assertGreater(math.dist(a,b), .0159)
        points, colors, _ = mesh('wave')
        for a,b in zip(points[::2],points[1::2]):
            self.assertGreater(math.dist(a,b), .0149)
        self.assertLess(max(map(max,colors[434:])), .23)

    def test_ring_and_rear_dome_seams(self):
        positions, colors, _ = mesh('wave')
        for start in (0, 434):
            for channel in (positions, colors):
                self.assertEqual(channel[start:start+2], channel[start+432:start+434])
        positions, colors, _ = mesh('nebula')
        for start in range(0, len(positions), 97):
            self.assertLess(math.dist(positions[start], positions[start+96]), 1e-6)
            self.assertEqual(colors[start], colors[start+96])
        self.assertNotEqual(colors[24*97], colors[24*97+48])

    def test_peripheral_stars_face_the_listener(self):
        points, _, _ = mesh('stars')
        for a, b, c in zip(points[::3], points[1::3], points[2::3]):
            # On a tangent plane, radial distances differ only at second order.
            radii = [math.hypot(*p) for p in (a,b,c)]
            self.assertLess(max(radii)-min(radii), .00005)


if __name__ == '__main__':
    unittest.main()

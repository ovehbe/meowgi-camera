"""Check the emulator's moving test pattern after Linux decodes each lens.

The emulator feed has blocks of color and hard edges. This is a test for that
specific scene, never a filter on real users' cameras.
"""
import unittest

from meowgi.webcam import HEIGHT, WIDTH, SIZE


def check_pattern(frame):
    assert len(frame) == SIZE
    # Sample inside the picture, excluding the black bars around portrait video.
    left, right = WIDTH // 2 - 168, WIDTH // 2 + 168
    previous = None
    stripes = detail = 0
    for y in range(HEIGHT):
        line = frame[y * WIDTH + left:y * WIDTH + right:5]
        if max(line) - min(line) >= 24:
            detail += 1
        if previous and sum(abs(a - b) > 18 for a, b in zip(line, previous)) > len(line) // 3:
            stripes += 1
        previous = line
    # A zeroed chroma plane can produce green even when luma looks plausible.
    plane = WIDTH * HEIGHT
    for offset in (plane, plane + plane // 4):
        samples = [frame[offset + y * (WIDTH // 2) + x]
                   for y in range(0, HEIGHT // 2, 5)
                   for x in range(left // 2, right // 2, 7)]
        assert sum(8 < v < 247 for v in samples) > len(samples) * .7, "Invalid chroma"
    assert stripes < HEIGHT * .16, f"Horizontal banding on {stripes} rows"
    assert detail > HEIGHT * .04, f"Only {detail} rows have horizontal detail"
    return stripes, detail


class PictureTest(unittest.TestCase):
    def test_good_and_corrupt_lens_frames(self):
        line = bytes([40, 90, 160, 215]) * (WIDTH // 4)
        y = line * HEIGHT
        uv = bytes([128]) * (WIDTH * HEIGHT // 2)
        check_pattern(y + uv)
        stripes = bytes([30]) * WIDTH + bytes([155]) * WIDTH
        with self.assertRaisesRegex(AssertionError, "banding"):
            check_pattern(stripes * (HEIGHT // 2) + uv)
        with self.assertRaisesRegex(AssertionError, "chroma"):
            check_pattern(y + bytes(len(uv)))
        with self.assertRaisesRegex(AssertionError, "detail"):
            check_pattern(bytes(len(y)) + uv)

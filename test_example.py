import unittest
from datetime import time
import example


class TestExample(unittest.TestCase):
    def test_first_visit_and_radius(self):
        self.assertEqual(example.credit(time(7), 1200), 0.25)
        with self.assertRaises(ValueError):
            example.credit(time(7), 1201)

    def test_checkout(self):
        with self.assertRaises(ValueError):
            example.credit(time(10,59,59), 50, arrival=time(8))
        self.assertEqual(example.credit(time(11), 50, arrival=time(8)), 0.5)
        self.assertEqual(example.credit(time(14), 50, arrival=time(8)), 1)

    def test_rejections(self):
        for params in [dict(matched=False), dict(closed=True)]:
            with self.assertRaises(ValueError):
                example.credit(time(9), 20, **params)

    def test_close(self):
        with self.assertRaises(ValueError):
            example.credit(time(18), 0)


if __name__ == "__main__":
    unittest.main()

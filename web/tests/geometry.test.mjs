import test from "node:test";
import assert from "node:assert/strict";
import {
  fullCrop,
  moveCrop,
  even,
  moveCut,
  bounds,
  flatten,
  outputSize,
} from "../src/geometry.ts";

test("crop stays inside source and keeps at least ten percent per axis", () => {
  assert.deepEqual(moveCrop(fullCrop(), "nw", 2, 2), [0.9, 0.9, 1, 1]);
  assert.deepEqual(
    moveCrop([0.2, 0.2, 0.5, 0.5], "move", -1, 1),
    [0, 0.7, 0.3, 1],
  );
});
test("dividers cannot cross neighbors", () => {
  const c = even(3),
    d = moveCut(c, 0, 1);
  assert.ok(d[0] < d[1]);
  assert.ok(d[1] - d[0] >= 0.01499);
});
test("odd overlap rows are shared exactly by adjacent pages", () => {
  assert.deepEqual(bounds(fullCrop(), even(2), 50, 0, 20, 10), [0, 0, 20, 7]);
  assert.deepEqual(bounds(fullCrop(), even(2), 50, 1, 20, 10), [0, 4, 20, 10]);
});
test("tiny crops always produce nonempty bounded pages", () => {
  for (let h = 1; h <= 64; h++)
    for (let n = 1; n <= 16; n++) {
      let last = 0;
      const c = even(n);
      for (let i = 0; i < n; i++) {
        const [l, t, r, b] = bounds(fullCrop(), c, 0, i, 1, h);
        assert.ok(l >= 0 && r <= 1 && r > l && t >= 0 && b <= h && b > t);
        assert.ok(t <= last);
        last = b;
      }
      assert.equal(last, h);
    }
});
test("image page order follows selection while keeping per-image counts", () => {
  const im = [{ cuts: even(2) }, { cuts: even(3) }];
  assert.deepEqual(
    flatten(im).map((p) => [p.image, p.page]),
    [
      [0, 0],
      [0, 1],
      [1, 0],
      [1, 1],
      [1, 2],
    ],
  );
});
test("long images have bounded output size while keeping nonzero dimensions", () => {
  assert.deepEqual(outputSize(1, 65536), [1, 2048]);
  assert.deepEqual(outputSize(100, 200), [100, 200]);
});

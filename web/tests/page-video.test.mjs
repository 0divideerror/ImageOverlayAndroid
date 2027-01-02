import { test } from "node:test";
import assert from "node:assert/strict";
import { pageMovie, pageTime, timePage } from "../src/page-video.ts";

// Synthetic 32x32 solid-color AVC IDRs (no audio or third-party assets).
const bytes = (s) => new Uint8Array(Buffer.from(s, "base64"));
const config = bytes("AULACv/hABVnQsAK3JbARAAAAwAEAAADABA8SJ4BAAVozg8sgA==");
const red = bytes("AAAAFmWIhAS8RigACovHAAEo2OAAL60nXXg=");
const blue = bytes("AAAAFmWIhAS8RigADMTHAAF9aOAAIkMnXXg=");

test("Ten-second skips move one page forward and backward from the center", () => {
  assert.deepEqual([0, 1, 2, 1].map(pageTime), [5, 15, 25, 15]);
  assert.deepEqual(
    [5, 15, 25, 15].map((t) => timePage(t, 3)),
    [0, 1, 2, 1],
  );
  assert.equal(timePage(30, 3), 2);
  assert.equal(timePage(-1, 3), 0);
});

test("MP4 contains a ten-second all-sync interval for each page without interleaving", async () => {
  const movie = pageMovie(32, 32, config, [red, blue, red]);
  assert.equal(movie.type, "video/mp4");
  const data = Buffer.from(await movie.arrayBuffer());
  const field = (type) => data.indexOf(type) + 4;
  const stts = field("stts");
  assert.deepEqual(
    [4, 8, 12].map((n) => data.readUInt32BE(stts + n)),
    [1, 60, 500],
  );
  const stsz = field("stsz");
  assert.equal(data.readUInt32BE(stsz + 8), 60);
  const offset = data.readUInt32BE(field("stco") + 8);
  assert.equal(offset, field("mdat"));
  assert.equal(data.indexOf("stss"), -1); // All samples are sync by ISO BMFF default.
  for (let i = 0; i < 60; i++) {
    const expected = i >= 20 && i < 40 ? blue : red;
    assert.deepEqual(
      data.subarray(
        offset + i * expected.length,
        offset + (i + 1) * expected.length,
      ),
      Buffer.from(expected),
    );
  }
});

test("Empty and oversized media fail before a movie is allocated", () => {
  assert.throws(() => pageMovie(32, 32, config, []));
  assert.throws(
    () => pageMovie(32, 32, config, [new Uint8Array(7 * 1024 * 1024)]),
    /size limit/,
  );
});

// A deliberately small ISO BMFF writer for a single AVC video track: no audio,
// composition offsets, fragments or inter frames. All samples are sync samples.
export const PAGE_SECONDS = 10;
const FPS = 2;
const SAMPLES_PER_PAGE = PAGE_SECONDS * FPS;
const MAX_MEDIA_BYTES = 128 * 1024 * 1024;
const TIMESCALE = 1000;

type Bytes = Uint8Array<ArrayBuffer>;
const zeros = (length: number): Bytes => new Uint8Array(length);
const ascii = (value: string): Bytes => new TextEncoder().encode(value);
function ints(size: 2 | 4, ...values: number[]): Bytes {
  const bytes = zeros(size * values.length);
  const view = new DataView(bytes.buffer);
  values.forEach((v, i) => {
    if (size === 2) view.setUint16(i * size, v);
    else view.setUint32(i * size, v);
  });
  return bytes;
}
const u16 = (...v: number[]) => ints(2, ...v);
const u32 = (...v: number[]) => ints(4, ...v);
function join(...parts: Bytes[]): Bytes {
  const result = zeros(parts.reduce((n, p) => n + p.length, 0));
  let offset = 0;
  for (const p of parts) {
    result.set(p, offset);
    offset += p.length;
  }
  return result;
}
function box(type: string, ...parts: Bytes[]): Bytes {
  return join(
    u32(8 + parts.reduce((n, p) => n + p.length, 0)),
    ascii(type),
    ...parts,
  );
}
const full = (type: string, flags: number, ...parts: Bytes[]) =>
  box(type, u32(flags), ...parts);
const matrix = u32(65536, 0, 0, 0, 65536, 0, 0, 0, 0x40000000);

/** Seek to the middle of the selected 10-second page, not a boundary. */
export const pageTime = (page: number) =>
  page * PAGE_SECONDS + PAGE_SECONDS / 2;
/** Map a media time to a bounded page, including the exact end of the video. */
export const timePage = (time: number, count: number) =>
  Math.min(count - 1, Math.max(0, Math.floor(time / PAGE_SECONDS)));

/** Package one independently encoded IDR access unit per page as a 2fps
 * all-sync MP4. Repeating identical IDRs yields the same static picture at
 * every seek point without encoding duplicate frames or storing decoded pages. */
export function pageMovie(
  width: number,
  height: number,
  config: Bytes,
  pages: Bytes[],
): Blob {
  if (!pages.length || !config.length || pages.some((p) => !p.length))
    throw Error("missing AVC samples");
  const mediaLength = pages.reduce(
    (n, p) => n + p.length * SAMPLES_PER_PAGE,
    0,
  );
  if (mediaLength > MAX_MEDIA_BYTES) throw Error("video size limit");
  const count = pages.length * SAMPLES_PER_PAGE;
  const delta = TIMESCALE / FPS;
  const duration = count * delta;
  const ftyp = box("ftyp", ascii("isom"), u32(512), ascii("isomiso2avc1mp41"));
  const avc1 = box(
    "avc1",
    zeros(6),
    u16(1),
    zeros(16),
    u16(width, height),
    u32(0x480000, 0x480000, 0),
    u16(1),
    zeros(32),
    u16(24, 0xffff),
    box("avcC", config),
  );
  // One contiguous chunk, one sample description; absent stss means all sync.
  const sizes = pages.flatMap((p) =>
    Array<number>(SAMPLES_PER_PAGE).fill(p.length),
  );
  const makeMoov = (offset: number) => {
    const stbl = box(
      "stbl",
      full("stsd", 0, u32(1), avc1),
      full("stts", 0, u32(1, count, delta)),
      full("stsc", 0, u32(1, 1, count, 1)),
      full("stsz", 0, u32(0, count, ...sizes)),
      full("stco", 0, u32(1, offset)),
    );
    const minf = box(
      "minf",
      full("vmhd", 1, zeros(8)),
      box("dinf", full("dref", 0, u32(1), full("url ", 1))),
      stbl,
    );
    const mdia = box(
      "mdia",
      full("mdhd", 0, u32(0, 0, TIMESCALE, duration), u16(0x55c4, 0)),
      full("hdlr", 0, u32(0), ascii("vide"), zeros(12), ascii("Video\0")),
      minf,
    );
    const trak = box(
      "trak",
      full(
        "tkhd",
        7,
        u32(0, 0, 1, 0, duration),
        zeros(8),
        u16(0, 0, 0, 0),
        matrix,
        u32(width * 65536, height * 65536),
      ),
      mdia,
    );
    return box(
      "moov",
      full(
        "mvhd",
        0,
        u32(0, 0, TIMESCALE, duration, 65536),
        u16(256, 0),
        zeros(8),
        matrix,
        zeros(24),
        u32(2),
      ),
      trak,
    );
  };
  const moov = makeMoov(ftyp.length + makeMoov(0).length + 8);
  const samples = pages.flatMap((p) => Array<Bytes>(SAMPLES_PER_PAGE).fill(p));
  return new Blob(
    [ftyp, moov, u32(mediaLength + 8), ascii("mdat"), ...samples],
    {
      type: "video/mp4",
    },
  );
}

/** Encode cropped pages sequentially, keeping only encoded data and one canvas.
 * The caller owns cancellation and may invalidate the snapshot while flushing. */
export async function encodePages(
  canvas: HTMLCanvasElement,
  count: number,
  draw: (index: number) => void,
  current: () => boolean,
): Promise<Blob> {
  if (!globalThis.VideoEncoder || !globalThis.VideoFrame)
    throw Error("WebCodecs unsupported");
  const config: VideoEncoderConfig = {
    codec:
      Math.ceil(canvas.width / 16) * Math.ceil(canvas.height / 16) <= 3600
        ? "avc1.42001f"
        : "avc1.420033",
    width: canvas.width,
    height: canvas.height,
    bitrate: 2_000_000,
    framerate: FPS,
    latencyMode: "realtime",
    avc: { format: "avc" },
  };
  if (!(await VideoEncoder.isConfigSupported(config)).supported)
    throw Error("AVC encoder unsupported");
  if (!current()) throw Error("cancelled");
  const pages: Bytes[] = [];
  let description: Bytes | null = null;
  let failure: unknown;
  let mediaLength = 0;
  const encoder = new VideoEncoder({
    error: (error) => {
      failure = error;
    },
    output: (chunk, meta) => {
      if (failure) return;
      if (chunk.type !== "key") {
        failure = Error("expected keyframe");
        return;
      }
      const desc = meta?.decoderConfig?.description;
      if (desc) {
        const bytes = new Uint8Array(
          ArrayBuffer.isView(desc)
            ? new Uint8Array(desc.buffer, desc.byteOffset, desc.byteLength)
            : new Uint8Array(desc),
        );
        if (
          description &&
          (description.length !== bytes.length ||
            description.some((v, i) => v !== bytes[i]))
        ) {
          failure = Error("AVC configuration changed");
          return;
        }
        description = bytes;
      }
      mediaLength += chunk.byteLength * SAMPLES_PER_PAGE;
      if (mediaLength > MAX_MEDIA_BYTES) {
        failure = Error("video size limit");
        return;
      }
      const bytes = zeros(chunk.byteLength);
      chunk.copyTo(bytes);
      pages.push(bytes);
    },
  });
  try {
    encoder.configure(config);
    for (let i = 0; i < count; i++) {
      if (!current()) throw Error("cancelled");
      draw(i);
      const frame = new VideoFrame(canvas, {
        timestamp: (i * 1_000_000) / FPS,
        duration: 1_000_000 / FPS,
      });
      try {
        encoder.encode(frame, { keyFrame: true });
      } finally {
        frame.close();
      }
      await encoder.flush();
      if (failure) throw failure;
      if (pages.length !== i + 1) throw Error("missing encoded page");
    }
    if (!current() || !description) throw Error("missing AVC configuration");
    return pageMovie(canvas.width, canvas.height, description, pages);
  } finally {
    if (encoder.state !== "closed") encoder.close();
  }
}

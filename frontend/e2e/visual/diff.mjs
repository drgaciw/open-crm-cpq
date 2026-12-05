/**
 * Per-pixel RGBA diff for the visual gate (a small stand-in for pixelmatch, which is
 * not installed). Pure functions over decoded RGBA buffers so they can be unit-tested
 * without a browser.
 */

/** Default share of differing pixels (percent) above which a screen is a regression. */
export const DEFAULT_THRESHOLD_PERCENT = 0.5;

/**
 * Default per-channel tolerance (0-255). Absorbs anti-aliasing / sub-pixel noise so a
 * pixel only counts as "different" when some channel moves by more than this.
 */
export const DEFAULT_CHANNEL_TOLERANCE = 16;

/**
 * Compare two RGBA images.
 *
 * Images of different sizes are compared over the union of both areas: pixels that
 * exist in only one image always count as different (a page that grew taller is a
 * visual change).
 *
 * @param {{width:number,height:number,data:Uint8Array}} a baseline
 * @param {{width:number,height:number,data:Uint8Array}} b actual
 * @param {{channelTolerance?:number}} [options]
 * @returns {{width:number,height:number,totalPixels:number,diffPixels:number,diffPercent:number,sizeMismatch:boolean,diff:{width:number,height:number,data:Uint8Array}}}
 */
export function diffImages(a, b, { channelTolerance = DEFAULT_CHANNEL_TOLERANCE } = {}) {
  assertImage(a, 'baseline');
  assertImage(b, 'actual');
  const width = Math.max(a.width, b.width);
  const height = Math.max(a.height, b.height);
  const out = new Uint8Array(width * height * 4);
  let diffPixels = 0;
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const o = (y * width + x) * 4;
      const inA = x < a.width && y < a.height;
      const inB = x < b.width && y < b.height;
      let different;
      let gray = 255;
      if (inA && inB) {
        const ia = (y * a.width + x) * 4;
        const ib = (y * b.width + x) * 4;
        different =
          Math.abs(a.data[ia] - b.data[ib]) > channelTolerance ||
          Math.abs(a.data[ia + 1] - b.data[ib + 1]) > channelTolerance ||
          Math.abs(a.data[ia + 2] - b.data[ib + 2]) > channelTolerance ||
          Math.abs(a.data[ia + 3] - b.data[ib + 3]) > channelTolerance;
        // Faded grayscale of the baseline as context for the highlighted pixels.
        const lum = 0.299 * a.data[ia] + 0.587 * a.data[ia + 1] + 0.114 * a.data[ia + 2];
        gray = Math.round(255 - (255 - lum) * 0.2);
      } else {
        different = true;
      }
      if (different) {
        diffPixels++;
        out[o] = 255;
        out[o + 1] = 0;
        out[o + 2] = 255; // magenta: not a colour the SLDS palette uses
      } else {
        out[o] = gray;
        out[o + 1] = gray;
        out[o + 2] = gray;
      }
      out[o + 3] = 255;
    }
  }
  const totalPixels = width * height;
  return {
    width,
    height,
    totalPixels,
    diffPixels,
    diffPercent: totalPixels === 0 ? 0 : (diffPixels / totalPixels) * 100,
    sizeMismatch: a.width !== b.width || a.height !== b.height,
    diff: { width, height, data: out },
  };
}

/**
 * True when the comparison is a regression at the given threshold (percent of pixels).
 * A size change is always a regression, whatever the pixel share.
 */
export function isRegression(result, thresholdPercent = DEFAULT_THRESHOLD_PERCENT) {
  return result.sizeMismatch || result.diffPercent > thresholdPercent;
}

/** Parse a threshold like "0.5", "0.5%" into a percent number; throws on junk. */
export function parseThreshold(value) {
  const n = Number(String(value).trim().replace(/%$/, ''));
  if (!Number.isFinite(n) || n < 0 || n > 100) throw new Error(`Invalid threshold "${value}": expected a percent between 0 and 100`);
  return n;
}

function assertImage(img, label) {
  if (!img || !Number.isInteger(img.width) || !Number.isInteger(img.height) || !img.data) {
    throw new Error(`diffImages: ${label} is not an image`);
  }
  if (img.data.length !== img.width * img.height * 4) {
    throw new Error(`diffImages: ${label} data length does not match ${img.width}x${img.height} RGBA`);
  }
}

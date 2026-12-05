import type { Dict } from '../i18n';
import type { TwinResult } from './types';

export const CARD_WIDTH = 1080;
export const CARD_HEIGHT = 1350;

export interface CardModel {
  headline: string;
  percent: string;
  me: string;
  twin: string;
  rows: { label: string; value: string; sub?: string }[];
  footer: string;
}

export function cardModel(result: TwinResult, dict: Dict): CardModel {
  return {
    headline: dict.cardHeadline,
    percent: `${result.compatibility}%`,
    me: `@${result.me.name}`,
    twin: `@${result.twin.name}`,
    rows: [
      { label: dict.core, value: result.core?.name ?? dict.none },
      { label: dict.outlier, value: result.outlier?.name ?? dict.none },
      { label: dict.gift, value: result.gift?.title ?? dict.none, sub: result.gift?.artist },
    ],
    footer: dict.cardFooter,
  };
}

/** Shortens [text] with an ellipsis until [measure] says it fits in [maxWidth]. */
export function fitText(text: string, maxWidth: number, measure: (s: string) => number): string {
  if (measure(text) <= maxWidth) return text;
  const chars = [...text];
  let low = 0;
  let high = chars.length;
  while (low < high) {
    const mid = Math.ceil((low + high) / 2);
    if (measure(chars.slice(0, mid).join('').trimEnd() + '…') <= maxWidth) low = mid;
    else high = mid - 1;
  }
  return chars.slice(0, low).join('').trimEnd() + '…';
}

const FONT = 'system-ui, -apple-system, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif';

export function drawCard(ctx: CanvasRenderingContext2D, model: CardModel): void {
  const W = CARD_WIDTH;
  const H = CARD_HEIGHT;
  const pad = 88;

  ctx.fillStyle = '#0e0f11';
  ctx.fillRect(0, 0, W, H);

  // Two overlapping circles: you and your twin.
  const glow = (x: number, y: number, r: number, color: string) => {
    const g = ctx.createRadialGradient(x, y, 0, x, y, r);
    g.addColorStop(0, color);
    g.addColorStop(1, 'rgba(14,15,17,0)');
    ctx.fillStyle = g;
    ctx.beginPath();
    ctx.arc(x, y, r, 0, Math.PI * 2);
    ctx.fill();
  };
  glow(360, 360, 420, 'rgba(235,116,59,0.55)');
  glow(720, 420, 420, 'rgba(213,16,7,0.45)');

  ctx.textBaseline = 'alphabetic';
  ctx.fillStyle = '#f4f1ea';
  ctx.font = `600 34px ${FONT}`;
  ctx.letterSpacing = '6px';
  ctx.fillText(model.headline, pad, pad + 30);
  ctx.letterSpacing = '0px';

  ctx.font = `800 300px ${FONT}`;
  ctx.fillText(model.percent, pad - 10, 470);

  ctx.font = `500 44px ${FONT}`;
  ctx.fillStyle = '#d9d4ca';
  const pair = `${model.me}  ×  ${model.twin}`;
  ctx.fillText(fitText(pair, W - pad * 2, (s) => ctx.measureText(s).width), pad, 560);

  let y = 700;
  for (const row of model.rows) {
    ctx.fillStyle = 'rgba(244,241,234,0.14)';
    ctx.fillRect(pad, y - 62, W - pad * 2, 2);
    ctx.fillStyle = '#eb743b';
    ctx.font = `600 30px ${FONT}`;
    ctx.fillText(row.label.toUpperCase(), pad, y);
    ctx.fillStyle = '#f4f1ea';
    ctx.font = `700 60px ${FONT}`;
    ctx.fillText(fitText(row.value, W - pad * 2, (s) => ctx.measureText(s).width), pad, y + 72);
    if (row.sub) {
      ctx.fillStyle = '#a9a39a';
      ctx.font = `500 36px ${FONT}`;
      ctx.fillText(fitText(row.sub, W - pad * 2, (s) => ctx.measureText(s).width), pad, y + 120);
    }
    y += row.sub ? 200 : 170;
  }

  ctx.fillStyle = '#8d877e';
  ctx.font = `500 28px ${FONT}`;
  ctx.fillText(model.footer, pad, H - pad + 10);
}

/** Renders the card to a PNG blob (1080×1350, the 4:5 portrait size social apps use). */
export async function renderCardPng(model: CardModel): Promise<Blob> {
  const canvas = document.createElement('canvas');
  canvas.width = CARD_WIDTH;
  canvas.height = CARD_HEIGHT;
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('canvas-unavailable');
  drawCard(ctx, model);
  return new Promise((resolve, reject) =>
    canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error('png-failed'))), 'image/png'),
  );
}

/** File-system-safe file name part (user names can contain "/", ":" etc.). */
export function safeFileName(value: string): string {
  return value.replace(/[^\p{L}\p{N}._-]+/gu, '_').slice(0, 60) || 'card';
}

export function downloadBlob(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

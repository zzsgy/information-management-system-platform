import { describe, expect, it } from 'vitest';
import { splitStickerText } from '../../src/platform/communityStickers';

describe('同事圈正文中的贴纸与表情', () => {
  it('历史贴纸、新灵狮和常用表情可相邻，并保留原文供纯文本客户端显示', () => {
    const body = '上班啦\n[贴纸·吃瓜][灵狮·收到啦]👀！';
    const parts = splitStickerText(body);
    expect(parts.map(part => part.text).join('')).toBe(body);
    expect(parts.flatMap(part => part.sticker ? [part.sticker.label] : [])).toEqual(['吃瓜', '收到啦']);
    expect(parts.filter(part => part.emoji).map(part => part.text)).toEqual(['👀']);
  });

  it('对未收录的贴纸标记和字面 HTML 保留原文', () => {
    const body = '普通文字 [灵狮·尚未发行] <img src=x> [贴纸·未知]';
    const parts = splitStickerText(body);
    expect(parts.map(part => part.text).join('')).toBe(body);
    expect(parts.every(part => !part.sticker && !part.emoji)).toBe(true);
  });

  it('保留完整的肤色及连字组合，只将独立的内置表情转换成动效', () => {
    const body = '👍🏽 👨‍👩‍👧‍👦 👀️';
    const parts = splitStickerText(body);
    expect(parts.map(part => part.text).join('')).toBe(body);
    expect(parts.filter(part => part.emoji).map(part => part.emoji)).toEqual(['👀']);
  });
});

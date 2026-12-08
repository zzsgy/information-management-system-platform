import { communityEmoji } from './communityEmoji';

/** 短句次序与每个图集的动画格位一致；已有萌芽贴纸保留原标记，供历史内容和账号收藏继续使用。 */
export const stickerPacks = [
  { id: 'daily', name: '灵狮日常', labels: ['早上好', '收到啦', '谢谢你', '辛苦啦', '赞一个', '晚安啦'] },
  { id: 'funny', name: '灵狮搞笑', labels: ['前排吃瓜', '让我康康', '笑出腹肌', '开饭啦', '下班冲鸭', '当场石化'] },
  { id: 'abstract', name: '灵狮抽象', labels: ['灵狮加载中', '灵魂出窍', '反复横跳', '脑洞大开', '原地起飞', '我先躺平'] },
  { id: 'sprouts', name: '萌芽', labels: ['吃瓜', '蹲一个', '捂脸', '比心', '收到', '抱抱', '好耶', '暗中观察'] },
] as const;

/** 贴纸包标识和组内序号定位图集，中文短句及可读标记用于显示、收藏和发言。 */
export interface CommunityStickerItem {
  pack: (typeof stickerPacks)[number]['id'];
  index: number;
  label: string;
  token: string;
}
export const communityStickers: CommunityStickerItem[] = stickerPacks.flatMap(pack =>
  pack.labels.map((label, index) => ({
    pack: pack.id, index, label, token: (pack.id === 'sprouts' ? '[贴纸·' : '[灵狮·') + label + ']',
  })),
);

/** 将两代贴纸和常用表情还原为插画；肤色及连字组合整段保留，避免拆开员工输入的复合表情。 */
const byToken = new Map(communityStickers.map(sticker => [sticker.token, sticker]));
const marker = /(\[(?:贴纸|灵狮)·[^\[\]\r\n]{1,12}\]|\p{Extended_Pictographic}[\uFE0E\uFE0F]?\p{Emoji_Modifier}?(?:\u200D\p{Extended_Pictographic}[\uFE0E\uFE0F]?\p{Emoji_Modifier}?)*)/gu;
export function splitStickerText(body: string) {
  return body.split(marker).filter(Boolean).map(text => {
    const symbol = text.endsWith('\uFE0F') ? text.slice(0, -1) : text;
    return { text, sticker: byToken.get(text), emoji: Object.hasOwn(communityEmoji, symbol) ? symbol : undefined };
  });
}

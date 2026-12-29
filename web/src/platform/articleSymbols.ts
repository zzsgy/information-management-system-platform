import { h, render } from "vue";
import Embed from "quill/blots/embed";
import { Delta } from "quill";
import CommunitySticker from "./CommunitySticker.vue";
import CommunityAnimatedEmoji from "./CommunityAnimatedEmoji.vue";
import { splitStickerText } from "./communityStickers";

/** 文库贴纸在编辑器中是一个可选中、可撤销的字符。存储仍然使用原社区的可读标记。 */
export class ArticleSymbol extends Embed {
  static blotName = "articleSymbol";
  static tagName = "SPAN";
  static className = "article-symbol";

  static create(value: string) {
    const node = super.create(value) as HTMLElement;
    node.dataset.symbol = value;
    return node;
  }
  static value(node: HTMLElement) {
    return node.dataset.symbol ?? "";
  }

  /** 嵌入物只允许平台原有符号，不把文字解析成 HTML。释放时同时解除动画观察。 */
  attach() {
    super.attach();
    const part = splitStickerText(
      ArticleSymbol.value(this.domNode as HTMLElement),
    )[0];
    if (part?.sticker)
      render(h(CommunitySticker, { sticker: part.sticker }), this.contentNode);
    else if (part?.emoji)
      render(
        h(CommunityAnimatedEmoji, { symbol: part.emoji }),
        this.contentNode,
      );
  }
  detach() {
    render(null, this.contentNode);
    super.detach();
  }
}

/** 先按原文字符偏移还原排版，再把每条标记换成一个贴纸，避免后续图片和标题错位。 */
export function withArticleSymbols(input: Delta) {
  const result = new Delta();
  for (const op of input.ops) {
    if (typeof op.insert !== "string") {
      result.push(op);
      continue;
    }
    for (const part of splitStickerText(op.insert))
      result.insert(
        part.emoji || part.sticker ? { articleSymbol: part.text } : part.text,
        op.attributes,
      );
  }
  return result;
}

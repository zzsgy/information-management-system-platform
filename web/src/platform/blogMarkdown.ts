import { defineComponent, h, type PropType, type VNodeChild } from 'vue';
import DocumentText from './PartyText.vue';
import { decodeNotice } from './announcementFormat';
import CommunityAnimatedEmoji from './CommunityAnimatedEmoji.vue';
import CommunitySticker from './CommunitySticker.vue';
import { splitStickerText } from './communityStickers';
import { renderMarkdownWithImages, type MarkdownImageDraft } from './markdownImages';

/** 博客文字仅允许选择平台主题色，保存为可读的 Markdown 链接，深色主题也使用对应色值。 */
export const blogColors = { brand: '主题色', success: '绿色', warning: '橙色', danger: '红色' } as const;

/** 仅转换由禁用原始 HTML 的平台 Markdown 解析器生成的节点；代码示例保留原文。 */
function contentNode(node: Node, literal = false): VNodeChild {
  if (node.nodeType === Node.TEXT_NODE) {
    const value = node.textContent ?? '';
    if (literal) return value;
    return splitStickerText(value).map(part => part.sticker ? h(CommunitySticker, { sticker: part.sticker })
      : part.emoji ? h(CommunityAnimatedEmoji, { symbol: part.emoji }) : part.text);
  }
  if (!(node instanceof Element)) return '';
  const tag = node.localName;
  const children = Array.from(node.childNodes, child => contentNode(child, literal || tag === 'code' || tag === 'pre'));
  const color = tag === 'a' && node.getAttribute('href')?.match(/^color:([a-z]+)$/)?.[1];
  if (color && Object.hasOwn(blogColors, color)) return h('span', { class: 'blog-color-' + color }, children);
  const attrs = Object.fromEntries(Array.from(node.attributes, attribute => [attribute.name, attribute.value]));
  return h(tag, attrs, children);
}

/** 编辑预览、审核与文章详情共用展示组件，调用方只提供自己的受权图片地址。 */
export const CommunityBlogBody = defineComponent({
  props: {
    value: { type: String, required: true },
    imageBase: { type: String, required: true },
    images: Array as PropType<MarkdownImageDraft[]>,
  },
  setup(props) {
    return () => {
      // 文库读者、审核人和作者分别提供自己的受控路径，只在该文档下按图片编号取图。
      const keys=Array.from(props.value.matchAll(/inline-image\/([0-9a-f-]{36})/g), m=>m[1]);
      const layout=decodeNotice(props.value,keys,100);
      const media=(id:string)=>props.images?.find(item=>item.id===id)?.dataUrl ?? props.imageBase+'/'+id;
      if(layout) return h(DocumentText,{key:props.value, class:"blog-body",notice:true,article:true,readonly:true,
        content:layout.content, formats:layout.formats, offsets:layout.offsets,media:(page:number)=>media(layout.keys[page-1])});
      const template = document.createElement('template');
      template.innerHTML = renderMarkdownWithImages(props.value, media, false, undefined, true);
      return h('div', {class: 'markdown-with-images blog-body'}, Array.from(template.content.childNodes, node => contentNode(node)));
    };
  },
});

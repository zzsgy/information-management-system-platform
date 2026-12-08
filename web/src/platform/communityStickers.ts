/** 平台原创贴纸。发布和账号收藏共用可读标记，通知、导出等纯文本视图也能读出短句。 */
export const communityStickers = ['吃瓜', '蹲一个', '捂脸', '比心', '收到', '抱抱', '好耶', '暗中观察'].map(
  (label, index) => ({ label, token: '[贴纸·' + label + ']', index }),
);

/** 只识别内置短句，未知标记和员工输入的其他内容始终作为普通文本展示。 */
const byToken = new Map(communityStickers.map(sticker => [sticker.token, sticker]));
const marker = /(\[贴纸·[^\[\]\r\n]{1,8}\])/gu;
export function splitStickerText(body: string) {
  return body.split(marker).filter(Boolean).map(text => ({ text, sticker: byToken.get(text) }));
}

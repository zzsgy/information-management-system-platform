import { api } from "./api";

/** 首页词的四种来源；固定模式始终指向个人清单里的一句话。 */
export type HomeQuoteMode = "fixed" | "personal" | "online" | "mixed";

/** 当前账号的服务端偏好，个人清单按添加顺序保存。 */
export interface HomeQuotePreferences {
  mode: HomeQuoteMode;
  personalQuotes: string[];
  fixedQuote: string;
}

/** 单句长度及清单容量与服务端校验一致。 */
export const maxHomeQuoteLength = 120;
export const maxPersonalQuotes = 50;

/** 首次渲染使用独立空清单，等待服务器返回该账号的设置。 */
export function defaultHomeQuotePreferences(): HomeQuotePreferences {
  return { mode: "online", personalQuotes: [], fixedQuote: "" };
}

/** 服务端按登录会话确定账号；后台读取不延长登录，读取失败交由首页提示。 */
export function loadHomeQuotePreferences(): Promise<HomeQuotePreferences> {
  return api<HomeQuotePreferences>("/portal/home/quote-preferences", {}, false);
}

/** 使用会话防伪令牌提交本人偏好；仅成功响应中的内容视为已保存。 */
export function saveHomeQuotePreferences(next: HomeQuotePreferences): Promise<HomeQuotePreferences> {
  return api<HomeQuotePreferences>("/portal/home/quote-preferences", {
    method: "PUT",
    body: JSON.stringify(next),
  });
}

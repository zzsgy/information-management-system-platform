/** 官网公开的网站图标以域名命名并随前端发布，浏览首页只加载当前用到的图片。 */
const bundledIcons = import.meta.glob<string>("./assets/site-icons/*.png", {
  eager: true,
  import: "default",
  query: "?no-inline",
});

/** 精确匹配站点域名，忽略 www 前缀；无内置图标的站点由列表生成首字图标。 */
export function siteIconForHost(hostname: string): string | undefined {
  const host = hostname.toLowerCase().replace(/^www\./, "");
  return bundledIcons[`./assets/site-icons/${host}.png`];
}

/** 老动态附带的投票和独立投票均以主帖 UUID 作为详情入口。 */
export function pollHash(id: string) {
  return "#/community?section=polls&poll=" + encodeURIComponent(id);
}

/** 保留所在站点与部署路径。分享时不携带原页面的查询串、筛选条件和个人信息。 */
export function pollLink(
  page: Pick<Location, "origin" | "pathname">,
  id: string,
) {
  return page.origin + page.pathname + pollHash(id);
}

/** 仅恢复站内的单项投票。登录时重新构造地址，拒绝重复、非 UUID 参数及外部跳转。 */
export function sharedPollHash(hash: string) {
  const [path, query] = hash.split("?");
  if (path !== "#/community") return null;
  const params = new URLSearchParams(query);
  const ids = params.getAll("poll");
  if (
    params.getAll("section").length !== 1 ||
    params.get("section") !== "polls" ||
    ids.length !== 1
  )
    return null;
  const id = ids[0]!;
  return /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(id)
    ? pollHash(id)
    : null;
}

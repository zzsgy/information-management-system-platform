import { describe, expect, it } from "vitest";
import {
  pollHash,
  pollLink,
  sharedPollHash,
} from "../../src/platform/pollLink";

/** 使用合成投票编号，验证分享地址与前端登录落点，不连接实际平台。 */
describe("社区投票分享", () => {
  const id = "869a8915-5824-43c0-ab88-45daa3cbb3f4";
  const target = "#/community?section=polls&poll=" + id;
  it("仅分享同站部署路径和这项投票的标识", () => {
    const page = new URL(
      "https://portal.example.org:8443/platform/?from=search#/community?post=another",
    );
    const url = pollLink(page, id);
    expect(url).toBe("https://portal.example.org:8443/platform/" + target);
    expect(new URL(url).hash).toBe(pollHash(id));
    expect(sharedPollHash(new URL(url).hash)).toBe(target);
  });
  it("只恢复投票本身，不转发多余参数", () => {
    expect(
      sharedPollHash(
        "#/community?poll=" + id + "&section=polls&next=https://example.org",
      ),
    ).toBe(target);
  });
  it.each([
    "",
    "#/home",
    "#/community?section=polls",
    "#/community?post=" + id,
    "#/community-admin?section=polls&poll=" + id,
    target + "&poll=" + id,
    target + "&section=forum",
    target + "%2Fcomments",
    "#/community?section=polls&poll=https%3A%2F%2Fexample.org",
  ])("其他登录地址不保留投票目标 %s", (hash) => {
    expect(sharedPollHash(hash)).toBeNull();
  });
});

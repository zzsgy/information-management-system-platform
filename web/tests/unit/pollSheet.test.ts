import { describe, it, expect } from "vitest";
import {
  type Question,
  visibleQuestions,
  submission,
  issue,
  csvRow,
  importQuestions,
  lines,
} from "../../src/platform/pollSheet";

/** 用三层依赖验证换选、跳题及隐藏分支不计入统计。 */
const first: Question = {
  id: "q1",
  title: "是否参加",
  type: "SINGLE",
  options: ["是", "否"],
  rows: [],
  open: false,
  shuffle: false,
  min: 1,
  max: 1,
  required: true,
  ifId: "",
  ifValue: "",
};
const second: Question = {
  ...first,
  id: "q2",
  title: "最喜欢的活动",
  type: "MULTI",
  options: ["游泳", "篮球", "其他"],
  min: 2,
  max: 3,
  ifId: "q1",
  ifValue: "是",
};
const questions: Question[] = [
  first,
  second,
  {
    ...first,
    type: "LONG",
    title: "其他活动",
    id: "q3",
    ifId: "q2",
    ifValue: "其他",
  },
];
describe("多题投票和问卷", () => {
  it("文本批量导入保留矩阵和中文题干，不丢弃粘贴的未知内容", () => {
    const parsed = importQuestions(
      "【矩阵单选】体验如何？\n行：报到\n行：餐饮\n好\n一般\n\n【多行简答】其他建议",
    );
    expect(parsed[0].rowText).toBe("报到\n餐饮");
    expect(parsed[1].type).toBe("LONG");
    expect(() => importQuestions("【未知】反馈")).toThrow();
    expect(() => importQuestions("问题\n一")).toThrow();
  });
  it("前置题改选，隐藏回答不跟随答卷提交", () => {
    const a = { q1: ["否"], q2: ["篮球", "其他"], q3: ["滑雪"] };
    expect(visibleQuestions(questions, a)).toEqual([first]);
    expect(submission(questions, a)).toEqual({ q1: ["否"] });
    expect(visibleQuestions(questions, { ...a, q1: ["是"] })).toHaveLength(3);
  });
  it("部门内无可投候选时跳过本题及其后续分支", () => {
    const scoped = [first, { ...second, unavailable: true }, questions[2]];
    const a = { q1: ["是"], q2: ["篮球", "其他"], q3: ["滑雪"] };
    expect(visibleQuestions(scoped, a)).toEqual([first]);
    expect(submission(scoped, a)).toEqual({ q1: ["是"] });
  });
  it("不同题的必答、选择下限、矩阵漏填和排序完整性各自校验", () => {
    expect(issue(first)).toBeTruthy();
    expect(issue({ ...first, required: false }, ["  "])).toBe("");
    expect(issue(second, ["篮球"])).toBeTruthy();
    expect(issue(second, ["篮球", "其他"])).toBe("");
    expect(
      issue({ ...first, type: "MATRIX", rows: ["地点", "时间"] }, ["", "是"]),
    ).toBeTruthy();
    expect(issue({ ...first, type: "RANK" }, ["是"])).toBeTruthy();
    expect(issue({ ...first, type: "NUMBER" }, ["3.14"])).toBe("");
    expect(issue({ ...first, type: "NUMBER" }, ["3e5"])).toBeTruthy();
  });
  it("按行读入选项，导出对引号、换行和公式前缀进行转义", () => {
    expect(lines(" 是 \r\n\n 否 ")).toEqual(["是", "否"]);
    expect(csvRow(["  =1+2", '"标题"\n下一行', "@名字"])).toBe(
      '"\'  =1+2","""标题""\n下一行","\'@名字"\r\n',
    );
  });
});

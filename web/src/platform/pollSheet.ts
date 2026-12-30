/** 内部投票与问卷共用题库，各题用稳定键关联显示条件和答案。 */
export const questionTypes = {
  SINGLE: "单选",
  MULTI: "多选",
  SELECT: "下拉选择",
  RATING: "五星评分",
  NPS: "推荐度",
  RANK: "排序",
  MATRIX: "矩阵单选",
  TEXT: "单行填空",
  LONG: "多行简答",
  NUMBER: "数字",
  DATE: "日期",
} as const;
export const visibilityNames = {
  LIVE: "实时公开",
  AFTER: "提交后可见",
  CLOSED: "截止后公开",
  OWNER: "仅发起人可见",
} as const;
/** 投票范围相对实际填写人，名册选项以姓名和工号、部门名称和编码区分。 */
export const candidateNames = {
  TEXT: "普通选项",
  PERSON: "人员",
  DEPT: "部门",
} as const;
export const scopeNames = {
  ALL: "全员",
  SAME: "本部门",
  OTHER: "非本部门",
} as const;
export const privacyNames = {
  PUBLIC: "公开",
  PRIVATE: "私密",
  CHOICE: "由添加人选择",
} as const;
export type Candidate = keyof typeof candidateNames;
export type Scope = keyof typeof scopeNames;
/** 题目及选项在发布后固定，开放征集仅可追加。 */
export interface Question {
  id: string;
  type: keyof typeof questionTypes;
  title: string;
  required: boolean;
  /** 候选、矩阵行名和多选数量范围。 */
  options: string[];
  rows: string[];
  min: number;
  max: number;
  /** 是否接受员工补充、随机显示和依赖的前置选择。 */
  open: boolean;
  candidate?: Candidate;
  scope?: Scope;
  privacy?: keyof typeof privacyNames;
  directory?: boolean;
  /** 名册候选不足时不强制作答。公开报表与私密报表各用独立列表。 */
  unavailable?: boolean;
  publicOptions?: string[];
  privateOptions?: string[];
  privateReport?: string[];
  shuffle: boolean;
  ifId: string;
  ifValue: string;
}
/** 投票和问卷共用一个地址、一个截止时刻和同一套答卷。 */
export interface Sheet {
  formKind: "POLL" | "SURVEY";
  questions: Question[];
  visibility: keyof typeof visibilityNames;
  frequency: "ONCE" | "DAILY";
}
/** 键为题目标识，排序和矩阵保留顺序，简答为一个字符串。 */
export type Answers = Record<string, string[]>;
/** 本人当前轮次答卷和授权统计。未授权时不返回任何分题结果。 */
export interface SheetData {
  sheet: Sheet;
  owner: boolean;
  pending: boolean;
  closed: boolean;
  mine: Answers | null;
  total: number;
  /** 按账号去重后的人数，预览时为空。 */
  voters?: number;
  counts?: { question: string; total: number }[];
  buckets?: {
    question: string;
    label: string;
    slot: number;
    votes: number;
    confidential?: boolean;
  }[];
}
/** 不同题型支持的配置与服务端保持一致。 */
export const choice = (q: Question) =>
  ["SINGLE", "MULTI", "SELECT"].includes(q.type);
export const hasOptions = (q: Question) =>
  choice(q) || ["RANK", "MATRIX"].includes(q.type);
/** 逐行导入选项，清理空行和空白，避免发起人看到的内容与正式选票有差异。 */
export const lines = (raw: string) =>
  raw
    .split(/\r?\n/)
    .map((v) => v.trim())
    .filter(Boolean);
/** 文本导入采用空行分题，保留题干和候选原文，不识别的题型整批退回。 */
export function importQuestions(raw: string) {
  const chunks = raw.trim().split(/\r?\n[ \t]*\r?\n+/);
  if (!raw.trim() || chunks.length > 80)
    throw new Error("请输入 1 至 80 道题，题目之间请空一行。");
  return chunks.map((chunk, index) => {
    const [titleLine, ...other] = lines(chunk);
    const match = titleLine.match(/^[【[]([^】\]]+)[】\]]\s*(.+)$/);
    const typeName = match?.[1] || "单选";
    const type = (Object.keys(questionTypes) as Question["type"][]).find(
      (t) => questionTypes[t] === typeName,
    );
    const prefix = "第 " + (index + 1) + " 题";
    if (!type || (!match && /^[【[]/.test(titleLine)))
      throw new Error(prefix + "的题型或标题无法识别。");
    const title = match?.[2] || titleLine;
    if (title.length > 240) throw new Error(prefix + "标题超过 240 字。");
    const rows =
      type === "MATRIX"
        ? other
            .filter((v) => v.startsWith("行："))
            .map((v) => v.substring(2).trim())
        : [];
    const options =
      type === "MATRIX" ? other.filter((v) => !v.startsWith("行：")) : other;
    if (type === "MATRIX" && (!rows.length || rows.some((r) => !r)))
      throw new Error(prefix + "请用「行：」标记矩阵各行。");
    if (
      ["SINGLE", "MULTI", "SELECT", "RANK", "MATRIX"].includes(type)
        ? options.length < 2
        : options.length > 0
    )
      throw new Error(prefix + "的选项数量不符，请检查题目之间是否有空行。");
    return { type, title, raw: options.join("\n"), rowText: rows.join("\n") };
  });
}

/** 只使用已经显示的前置题做判断。改选后隐藏分支的旧回答不参与提交。 */
export function visibleQuestions(questions: Question[], answers: Answers) {
  const shown = new Set<string>();
  return questions.filter((q) => {
    if (q.unavailable) return false;
    if (q.ifId && (!shown.has(q.ifId) || !answers[q.ifId]?.includes(q.ifValue)))
      return false;
    shown.add(q.id);
    return true;
  });
}
/** 根据实际显示顺序确定应提交的答案，不发送选填空值。 */
export function submission(questions: Question[], answers: Answers): Answers {
  const result: Answers = {};
  for (const q of visibleQuestions(questions, answers)) {
    const values = answers[q.id] || [];
    if (values.some((s) => s?.trim()))
      result[q.id] = values.map((s) => s?.trim() ?? "");
  }
  return result;
}
/** 显示必答和进度，选填题一旦开始作答也需符合题型范围。 */
export function issue(q: Question, answer: string[] = []) {
  if (!answer.some((v) => v?.trim())) return q.required ? "请完成此必答题" : "";
  if (q.type === "MULTI" && (answer.length < q.min || answer.length > q.max))
    return "请选择 " + q.min + " 至 " + q.max + " 项";
  if (q.type === "RANK" && answer.length !== q.options.length)
    return "请依次选完所有选项";
  if (q.type === "MATRIX" && answer.filter(Boolean).length !== q.rows.length)
    return "请逐行选择";
  if (
    q.type === "NUMBER" &&
    !/^-?[0-9]{1,16}(\.[0-9]{1,8})?$/.test(answer[0].trim())
  )
    return "请输入数字，整数最多 16 位，小数最多 8 位";
  return "";
}
/** 选择顺序仅影响呈现。新加选项继续追加，不重排员工正在填写的选项。 */
export function shuffled(options: string[]) {
  const result = options.slice();
  for (let i = result.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [result[i], result[j]] = [result[j], result[i]];
  }
  return result;
}
/** 导出仅含用户可见的文本，防止以公式起始的输入在表格软件中执行。 */
export function csvRow(values: string[]) {
  return (
    values
      .map(
        (v) =>
          '"' +
          (/^\s*[=+\-@＝＋－＠]/.test(v) ? "'" : "") +
          v.replaceAll('"', '""') +
          '"',
      )
      .join(",") + "\r\n"
  );
}

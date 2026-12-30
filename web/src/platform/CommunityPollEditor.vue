<script setup lang="ts">
import { computed, nextTick, ref } from "vue";
import { api, profile } from "./api";
import SheetDirectory from "./SheetDirectory.vue";
import SheetForm from "./SheetForm.vue";
import {
  type Question,
  type Sheet,
  type SheetData,
  choice,
  candidateNames,
  scopeNames,
  privacyNames,
  hasOptions,
  lines,
  importQuestions,
  questionTypes,
  visibilityNames,
} from "./pollSheet";

/** 合并入口后使用问卷类型发布，原有分享地址和整份提交接口保持不变。 */
const emit = defineEmits<{ published: [id: string]; cancel: [] }>();
type Draft = Question & { raw: string; rowText: string };
/** 每题可自由调整位置，条件引用稳定标识。 */
function make(type: Question["type"]): Draft {
  return {
    id: "q" + crypto.randomUUID(),
    title: "",
    type,
    required: true,
    options: [],
    rows: [],
    min: 1,
    max: 2,
    open: false,
    candidate: "TEXT",
    scope: "ALL",
    directory: false,
    privacy: "PUBLIC",
    shuffle: false,
    ifId: "",
    ifValue: "",
    raw: "",
    rowText: "",
  };
}
const doc = ref({
  title: "",
  body: "",
  start: "",
  end: "",
  frequency: "ONCE" as Sheet["frequency"],
  visibility: "OWNER" as Sheet["visibility"],
  list: [make("SINGLE")],
});
const busy = ref(false),
  error = ref(""),
  note = ref(""),
  preview = ref<SheetData>(),
  root = ref<HTMLElement>(),
  insertType = ref<Question["type"]>("SINGLE");
let retry: { json: string; id: string } | undefined;
/** 新草稿单独存放。旧投票和问卷草稿按账号读取，载入后沿用其参与设置。 */
const prefix = "ims-sheet-draft-" + profile.value?.user.id + "-";
const slotNames = {
  FORM: "当前草稿",
  SURVEY: "原问卷草稿",
  POLL: "原投票草稿",
};
type Slot = keyof typeof slotNames;
const available = ref<Slot[]>([]);
let active: Slot = "FORM";
let savedSnapshot: string | null = null;
try {
  available.value = (Object.keys(slotNames) as Slot[]).filter((slot) =>
    localStorage.getItem(prefix + slot),
  );
} catch {
  /* 浏览器可禁止本地存储，仍可直接发布。 */
}
/** 只操作选定的一份草稿，不覆盖另一种原有草稿。 */
function loadDraft(slot: Slot) {
  try {
    const raw = localStorage.getItem(prefix + slot);
    if (!raw) throw new Error();
    const value = JSON.parse(raw);
    if (!Array.isArray(value?.list) || !value.list.length) throw new Error();
    doc.value = {
      ...value,
      list: value.list.map((q: Draft) => ({ ...make(q.type), ...q })),
    };
    active = slot;
    savedSnapshot = raw;
    error.value = "";
    note.value = "已载入" + slotNames[slot] + "。";
  } catch {
    error.value = "无法载入这份草稿，请检查当前浏览器中的草稿。";
  }
}
/** 单次载入后恢复占位项，可重复选择同一草稿。 */
function selectDraft(event: Event) {
  const select = event.target as HTMLSelectElement;
  loadDraft(select.value as Slot);
  select.value = "";
}
function saveDraft() {
  try {
    const raw = JSON.stringify(doc.value);
    localStorage.setItem(prefix + active, raw);
    savedSnapshot = raw;
    if (!available.value.includes(active)) available.value.push(active);
    note.value = "草稿已保存在当前浏览器。";
  } catch {
    error.value = "当前浏览器无法保存草稿。";
  }
}
/** 只替换初始空白题，已有题目整批保留。 */
const bulk = ref(""),
  bulkError = ref(""),
  importPanel = ref<HTMLDetailsElement>();
const example =
  "【单选】最想参加的活动？\n运动会\n郊游\n\n【多选】偏好的时间？\n周五\n周六\n周日\n\n【多行简答】其他建议";
function appendText() {
  try {
    const parsed = importQuestions(bulk.value);
    const first = doc.value.list[0];
    const prior =
      doc.value.list.length === 1 &&
      !first.title &&
      !first.raw &&
      !first.options.length &&
      !first.rowText
        ? []
        : doc.value.list;
    if (prior.length + parsed.length > 80)
      throw new Error("追加后超过 80 题，请减少导入题数。");
    doc.value.list = [
      ...prior,
      ...parsed.map((item) => ({ ...make(item.type), ...item })),
    ];
    bulk.value = bulkError.value = "";
    note.value = "已导入 " + parsed.length + " 题，请核对题型和选项。";
    if (importPanel.value) importPanel.value.open = false;
  } catch (e) {
    bulkError.value = (e as Error).message;
  }
}
function move(index: number, delta: number) {
  const list = doc.value.list;
  list.splice(index + delta, 0, ...list.splice(index, 1));
}
/** 复制时不复用旧题号，防止答卷字段重叠。 */
async function add(source?: Draft, index = doc.value.list.length) {
  const next = make(insertType.value);
  doc.value.list.splice(
    index,
    0,
    source ? { ...source, options: [...source.options], id: next.id } : next,
  );
  await nextTick();
  root.value
    ?.querySelectorAll<HTMLInputElement>(".question-title")
    [index]?.focus();
}
function sources(i: number) {
  return doc.value.list
    .slice(0, i)
    .filter((v) => choice(v) && optionsFor(v).length);
}
function sourceLabels(i: number, id: string) {
  const q = sources(i).find((q) => q.id === id);
  return q ? optionsFor(q) : [];
}
/** 名册和自由文本分开暂存，避免切换来源时文字混入名册。 */
function changeKind(q: Draft, kind: Question["candidate"]) {
  q.candidate = kind;
  q.directory = kind !== "TEXT";
  q.scope = "ALL";
  q.options = [];
}
function useScope(q: Draft, scope: Question["scope"]) {
  q.scope = scope;
  if (scope !== "ALL") q.directory = true;
}
function optionsFor(q: Draft) {
  return choice(q) && q.directory ? q.options : lines(q.raw);
}
const questions = computed<Question[]>(() =>
  doc.value.list.map(({ raw, rowText, ...q }) => ({
    ...q,
    title:
      q.title.trim() ||
      (doc.value.list.length === 1 ? doc.value.title.trim() : ""),
    options: hasOptions(q)
      ? choice(q) && q.directory
        ? q.options
        : lines(raw)
      : [],
    candidate: choice(q) ? q.candidate : "TEXT",
    directory: choice(q) && q.directory,
    scope: choice(q) ? q.scope : "ALL",
    privacy: choice(q) && q.open ? q.privacy : "PUBLIC",
    rows: q.type === "MATRIX" ? lines(rowText) : [],
    open: choice(q) && q.open,
    shuffle: choice(q) && q.shuffle,
  })),
);
/** 发布和试填共用基本检查，正式写入由服务端重新判定。 */
function validate() {
  if (!doc.value.title.trim()) return "请填写问卷主题。";
  for (const [i, q] of questions.value.entries()) {
    const prefix = "第 " + (i + 1) + " 题";
    if (!q.title) return prefix + "缺少题目。";
    if (hasOptions(q) && !q.open && q.options.length < 2)
      return prefix + "至少需要两个选项。";
    if (
      q.type === "MULTI" &&
      (!Number.isInteger(q.min) ||
        !Number.isInteger(q.max) ||
        q.min < 1 ||
        q.max < q.min ||
        q.max > 50 ||
        (!q.open && q.max > q.options.length))
    )
      return prefix + "的多选范围有误。";
    if (q.type === "MATRIX" && !q.rows.length)
      return prefix + "需要填写矩阵行。";
    for (const list of [q.rows, q.options]) {
      if (
        list.length > (list === q.rows ? 20 : q.type === "RANK" ? 15 : 50) ||
        list.some((o) => o.length > 80)
      )
        return prefix + "的选项或行标题超出长度或数量限制。";
      if (
        new Set(list.map((o) => o.normalize("NFKC").toLowerCase())).size !==
        list.length
      )
        return prefix + "有重复的选项或行标题。";
    }
    if (q.ifId && !sourceLabels(i, q.ifId).includes(q.ifValue))
      return prefix + "需重新选择显示条件。";
  }
  return "";
}
/** 日期时间控件统一按北京时间解释。 */
function moment(v: string) {
  return v ? new Date(v + "+08:00").toISOString() : null;
}
async function submit(test: boolean) {
  if (busy.value) return;
  error.value = validate();
  note.value = "";
  if (error.value) return;
  const d = doc.value;
  const sheet: Sheet = {
    formKind: "SURVEY",
    visibility: d.visibility,
    frequency: d.frequency,
    questions: questions.value,
  };
  if (test) {
    preview.value = {
      sheet,
      owner: true,
      pending: false,
      closed: false,
      mine: null,
      total: 0,
    };
    await nextTick();
    root.value?.scrollIntoView({ block: "start" });
    return;
  }
  if (d.visibility === "CLOSED" && !d.end) {
    error.value = "请选择截止时间，或更换结果公开方式。";
    return;
  }
  busy.value = true;
  try {
    const startsAt = moment(d.start),
      closesAt = moment(d.end);
    if (closesAt && Date.parse(closesAt) <= Date.now())
      throw new Error("请选择未来的截止时间。");
    if (startsAt && closesAt && startsAt >= closesAt)
      throw new Error("开始时间须早于截止时间。");
    const json = JSON.stringify({
      ...sheet,
      title: d.title.trim(),
      body: d.body.trim(),
      startsAt,
      closesAt,
    });
    if (new TextEncoder().encode(json).length > 262144)
      throw new Error("题目内容超过 256 KB，请精简后发布。");
    if (retry?.json !== json) retry = { id: crypto.randomUUID(), json };
    const result = await api<{ id: string }>("/community/polls", {
      method: "POST",
      headers: { "X-Operation-Id": retry.id },
      body: json,
    });
    try {
      // 新建后直接发布不清除未载入的草稿，也保留其他标签页的新版本。
      const key = prefix + active;
      if (savedSnapshot && localStorage.getItem(key) === savedSnapshot)
        localStorage.removeItem(key);
    } catch {
      /* 正式提交已完成，不因本地存储不可用而重试。 */
    }
    emit("published", result.id);
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <section ref="root" class="forum-card sheet-editor sheet-stack">
    <template v-if="preview">
      <div class="sheet-between">
        <strong>员工试填 · 不计入统计</strong
        ><button class="secondary" @click="preview = undefined">
          返回编辑
        </button>
      </div>
      <h2>{{ doc.title }}</h2>
      <p v-if="doc.body">{{ doc.body }}</p>
      <SheetForm :data="preview" preview />
    </template>
    <fieldset v-else class="sheet-stack" :disabled="busy">
      <div class="sheet-between">
        <h2>发起问卷调查</h2>
        <div class="sheet-row">
          <button class="forum-text" @click="emit('cancel')">取消</button>
          <button
            v-if="available.length === 1"
            class="forum-text"
            @click="loadDraft(available[0])"
          >
            载入草稿
          </button>
          <select
            v-else-if="available.length > 1"
            aria-label="载入草稿"
            @change="selectDraft"
          >
            <option value="" disabled selected>载入草稿</option>
            <option v-for="slot in available" :key="slot" :value="slot">
              {{ slotNames[slot] }}
            </option>
          </select>
          <button class="secondary" @click="saveDraft">保存草稿</button>
        </div>
      </div>
      <small v-if="note" role="status">{{ note }}</small>
      <div class="sheet-stack sheet-basics">
        <label
          >问卷主题<input
            v-model="doc.title"
            maxlength="120"
            placeholder="例如：年会奖品调查"
        /></label>
        <label
          >补充说明（选填）<textarea
            v-model="doc.body"
            maxlength="3000"
            rows="2"
            placeholder="说明目的和参与方式"
          />
        </label>
        <h3>参与设置</h3>
        <div class="sheet-settings">
          <label
            >开始时间（北京）<input type="datetime-local" v-model="doc.start"
          /></label>
          <label
            >截止时间（北京）<input type="datetime-local" v-model="doc.end"
          /></label>
          <label
            >参与次数<select v-model="doc.frequency">
              <option value="ONCE">每人一次</option>
              <option value="DAILY">每天一次</option>
            </select></label
          >
          <label
            >统计结果<select v-model="doc.visibility">
              <option v-for="(label, t) in visibilityNames" :key="t" :value="t">
                {{ label }}
              </option>
            </select></label
          >
        </div>
        <small
          >时间留空表示立即开始、长期开放。发起人可导出不含账号的答卷，其他人仅按设置查看汇总。</small
        >
      </div>
      <div class="sheet-between">
        <h3>
          题目设计 <small>共 {{ doc.list.length }} 题</small>
        </h3>
        <small>每道题可独立设置，员工整份提交。</small>
      </div>
      <details ref="importPanel" class="sheet-import">
        <summary>从文本批量导入</summary>
        <div class="sheet-stack">
          <small
            >每题首行写【题型】和题目，选项每行一个，题间空一行。省略题型默认为单选。矩阵行以「行：」开头。</small
          >
          <textarea
            v-model="bulk"
            :placeholder="example"
            aria-label="题目文本"
            rows="7"
          />
          <div class="sheet-row">
            <button class="secondary" @click="appendText">导入题目</button>
            <small>支持{{ Object.values(questionTypes).join("、") }}</small>
          </div>
          <em role="alert" v-if="bulkError">{{ bulkError }}</em>
        </div>
      </details>
      <section v-for="(q, i) in doc.list" :key="q.id" class="sheet-question">
        <div class="sheet-between">
          <div class="sheet-row">
            <b class="sheet-number">{{ String(i + 1).padStart(2, "0") }}</b>
            <select v-model="q.type" :aria-label="'第' + (i + 1) + '题题型'">
              <option v-for="(label, t) in questionTypes" :key="t" :value="t">
                {{ label }}
              </option>
            </select>
            <label class="sheet-check-label"
              ><input type="checkbox" v-model="q.required" />必答</label
            >
          </div>
          <div class="sheet-row">
            <button class="forum-text" :disabled="i === 0" @click="move(i, -1)">
              上移</button
            ><button
              class="forum-text"
              :disabled="i === doc.list.length - 1"
              @click="move(i, 1)"
            >
              下移</button
            ><button
              class="forum-text"
              :disabled="doc.list.length >= 80"
              @click="add(q, i + 1)"
            >
              复制</button
            ><button
              class="forum-text"
              :disabled="doc.list.length === 1"
              @click="doc.list.splice(i, 1)"
            >
              删除
            </button>
          </div>
        </div>
        <input
          v-model="q.title"
          :aria-label="'第' + (i + 1) + '题题目'"
          class="question-title"
          maxlength="240"
          :placeholder="
            doc.list.length === 1 ? '填写题目，留空时使用主题' : '请填写题目'
          "
        />
        <div v-if="choice(q)" class="sheet-rules">
          <label
            >候选类型<select
              :value="q.candidate"
              @change="
                changeKind(
                  q,
                  ($event.target as HTMLSelectElement)
                    .value as Question['candidate'],
                )
              "
            >
              <option
                v-for="(label, key) in candidateNames"
                :key="key"
                :value="key"
              >
                {{ label }}
              </option>
            </select></label
          >
          <template v-if="q.candidate !== 'TEXT'">
            <label
              >投票范围<select
                :value="q.scope"
                @change="
                  useScope(
                    q,
                    ($event.target as HTMLSelectElement)
                      .value as Question['scope'],
                  )
                "
              >
                <option
                  v-for="(label, key) in scopeNames"
                  :key="key"
                  :value="key"
                >
                  {{ label }}
                </option>
              </select></label
            >
            <label
              >选项来源<select
                v-model="q.directory"
                :disabled="q.scope !== 'ALL'"
              >
                <option :value="true">仅系统名册</option>
                <option :value="false">自由填写</option>
              </select></label
            >
          </template>
          <label v-if="q.open"
            >补充项可见性<select v-model="q.privacy">
              <option
                v-for="(label, key) in privacyNames"
                :key="key"
                :value="key"
              >
                {{ label }}
              </option>
            </select></label
          >
        </div>
        <small v-if="choice(q) && q.scope !== 'ALL'"
          >按填写人所在部门筛选。可预设不同部门的候选，填写时仅展示符合范围的选项。候选不足且无法补充时跳过本题。</small
        >
        <div v-if="choice(q) && q.directory" class="sheet-stack">
          <div class="sheet-row">
            <strong>{{ q.open ? "起始选项（可留空）" : "候选选项" }}</strong
            ><small>已选 {{ q.options.length }} / 50</small>
          </div>
          <div v-if="q.options.length" class="sheet-row">
            <button
              type="button"
              class="sheet-badge"
              v-for="label in q.options"
              :key="label"
              :aria-label="'移除 ' + label"
              @click="q.options = q.options.filter((v) => v !== label)"
            >
              {{ label }}　×
            </button>
          </div>
          <SheetDirectory
            :candidate="q.candidate!"
            scope="ALL"
            :selected="q.options"
            :disabled="q.options.length >= 50"
            multiple
            @pick="q.options.push($event)"
          />
        </div>
        <div v-else-if="hasOptions(q)" class="hub-fields">
          <label v-if="q.type === 'MATRIX'"
            >矩阵行（最多 20 行）<textarea
              v-model="q.rowText"
              rows="3"
              placeholder="每行一个评价对象"
            />
          </label>
          <label
            >{{
              q.type === "MATRIX"
                ? "列选项"
                : q.open
                  ? "起始选项（可留空）"
                  : "候选选项"
            }}<textarea
              v-model="q.raw"
              rows="3"
              placeholder="每行一项，支持批量粘贴"
            />
          </label>
        </div>
        <div class="sheet-row" v-if="choice(q)">
          <label v-if="q.type === 'MULTI'" class="sheet-check-label"
            >最少选<input type="number" min="1" max="50" v-model.number="q.min"
          /></label>
          <label v-if="q.type === 'MULTI'" class="sheet-check-label"
            >最多选<input type="number" min="1" max="50" v-model.number="q.max"
          /></label>
          <label class="sheet-check-label"
            ><input type="checkbox" v-model="q.open" />允许同事补充选项</label
          >
          <label class="sheet-check-label"
            ><input type="checkbox" v-model="q.shuffle" />随机排列选项</label
          >
        </div>
        <small v-if="choice(q) && q.open && q.privacy !== 'PUBLIC'"
          >私密补充项仅添加人和发起人可见，投票墙不展示。</small
        >
        <div v-if="sources(i).length || q.ifId" class="sheet-flex">
          <span>显示条件</span
          ><select
            v-model="q.ifId"
            aria-label="条件题目"
            @change="q.ifValue = ''"
          >
            <option value="">始终显示</option>
            <option v-for="s in sources(i)" :key="s.id" :value="s.id">
              第 {{ doc.list.indexOf(s) + 1 }} 题 · {{ s.title }}
            </option>
          </select>
          <template v-if="q.ifId"
            ><span>选中</span
            ><select v-model="q.ifValue" aria-label="条件选项">
              <option value="">请选择选项</option>
              <option v-for="option in sourceLabels(i, q.ifId)" :key="option">
                {{ option }}
              </option>
            </select></template
          >
        </div>
      </section>
      <div class="sheet-row">
        <select v-model="insertType" aria-label="新增题型">
          <option v-for="(label, t) in questionTypes" :key="t" :value="t">
            {{ label }}
          </option>
        </select>
        <button
          class="secondary"
          @click="add()"
          :disabled="doc.list.length >= 80"
        >
          ＋ 添加题目
        </button>
      </div>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <div class="hub-actions">
        <button class="secondary" @click="submit(true)">预览试填</button
        ><button class="primary" @click="submit(false)">
          {{ busy ? "正在发布…" : "发布问卷" }}
        </button>
      </div>
    </fieldset>
  </section>
</template>

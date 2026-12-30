<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { computed, ref, watch, onMounted } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { api, can, query, profile } from "./api";
import { money, categories, vehicleItems, type Expense } from "./expenses";
import VehicleRemove from "./VehicleRemove.vue";
import ExpenseForm from "./ExpenseForm.vue";
/** 车辆管理显示车费明细；独立费用菜单展示获授权的全部分类。 */
const props = defineProps<{
  vehicle?: boolean;
  supervisor?: boolean;
  admin?: boolean;
}>();
const manage = computed(
  () =>
    (props.vehicle && props.admin) ||
    can(props.vehicle ? "PLATFORM.VEHICLE_MANAGE" : "PLATFORM.EXPENSE_MANAGE"),
);
/** 主管可新增费用，行政经理在车辆入口额外获得更正与移除权限。 */
const register = computed(
  () => manage.value || (props.vehicle && props.supervisor),
);
interface Book {
  page: number;
  total: number;
  amount: number;
  hasNext: boolean;
  items: Expense[];
  groups: { label: string; amount: number; count: number }[];
}
const result = ref<Book>(),
  target = ref<Expense>(),
  editing = ref(false);
const loading = ref(false),
  error = ref("");
/** 列标识只使用可见的业务字段。两张表分别以发生日期、车牌为首列。 */
const labels = {
  occurredOn: "发生日期",
  plate: "车牌号",
  category: "费用类别",
  item: "费用项目",
  department: "部门",
  editor: "经办人",
  amount: "金额（元）",
  source: "来源",
  odometer: "保养里程（公里）",
  nextService: "下次保养",
  note: "备注",
};
type Column = keyof typeof labels;
const order: Column[] = props.vehicle
  ? [
      "plate",
      "occurredOn",
      "item",
      "amount",
      "department",
      "editor",
      "source",
      "odometer",
      "nextService",
      "note",
      "category",
    ]
  : [
      "occurredOn",
      "category",
      "item",
      "amount",
      "department",
      "editor",
      "plate",
      "note",
      "source",
      "odometer",
      "nextService",
    ];
const defaults = () => order.slice(0, props.vehicle ? 10 : 8);
// 仅保存列名，不在浏览器留存费用内容或筛选值。
const storageKey =
  "ims.expense.columns." +
  profile.value?.user.id +
  "." +
  (props.vehicle ? "vehicle" : "all");
function readColumns() {
  try {
    const saved: unknown = JSON.parse(
      localStorage.getItem(storageKey) ?? "null",
    );
    const valid = order.filter(
      (k) => Array.isArray(saved) && saved.includes(k),
    );
    if (valid.length) return valid;
  } catch {
    /* 禁用存储时仍可在本页调整。 */
  }
  return defaults();
}
const selected = ref<Column[]>(readColumns());
const visible = computed(() =>
  order.filter((key) => selected.value.includes(key)),
);
watch(selected, (columns) => {
  try {
    localStorage.setItem(storageKey, JSON.stringify(columns));
  } catch {
    /* 存储不可用只影响下次访问。 */
  }
});
const showColumns = ref(false),
  advanced = ref(false);
/** 表头与数据始终按同一列序渲染，保养零里程不视为空值。 */
function cell(row: Expense, key: Column) {
  if (key === "source") return row.tripId ? "随车费用" : "单独登记";
  if (key === "amount") return money(row.amount);
  const value = row[key];
  return value === null || value === undefined || value === "" ? "—" : value;
}
/** 日期、金额和里程均为闭区间，更多筛选收起后仍显示已填条件数量。 */
const more = () => ({
  plate: "",
  item: "",
  department: "",
  editor: "",
  note: "",
  source: "",
  minAmount: "",
  maxAmount: "",
  minKm: "",
  maxKm: "",
  serviceFrom: "",
  serviceTo: "",
});
const blank = () => ({
  keyword: "",
  from: "",
  to: "",
  category: "",
  ...more(),
});
const filters = ref(blank());
const extraCount = computed(
  () =>
    Object.keys(more()).filter(
      (key) => filters.value[key as keyof ReturnType<typeof more>] !== "",
    ).length,
);
let revision = 0,
  applied = blank();
/** 明细与汇总一次读取，过期响应不会覆盖当前查询。 */
async function load(page = 1, apply = true) {
  if (apply) applied = { ...filters.value };
  const token = ++revision;
  loading.value = true;
  error.value = "";
  try {
    const data = await api<Book>(
      (props.vehicle ? "/office/car-costs?" : "/office/expenses?") +
        query({ ...applied, page }),
    );
    if (token === revision) {
      if (!data.items.length && page > 1) {
        void load(1, false);
        return;
      }
      result.value = data;
    }
  } catch (e) {
    if (token === revision) {
      error.value = (e as Error).message;
      result.value = undefined;
    }
  } finally {
    if (token === revision) loading.value = false;
  }
}
onMounted(() => load());
function edit(row?: Expense) {
  target.value = row;
  editing.value = true;
}
function saved() {
  editing.value = false;
  void load(target.value ? result.value?.page : 1, false);
}
</script>
<template>
  <section class="cost-page">
    <header class="page-heading">
      <div>
        <div class="eyebrow">行政管理</div>
        <h1>{{ vehicle ? "车辆管理" : "费用统计" }}</h1>
        <p>
          {{
            vehicle
              ? "记录每辆车的支出与保养，费用同步计入行政统计。"
              : "查看各类行政支出的合计和明细，车辆费用自动汇入。"
          }}
        </p>
      </div>
      <button v-if="register" class="primary" @click="edit()">
        <Icon name="plus" :size="16" />{{
          vehicle ? "登记费用或保养" : "登记费用"
        }}
      </button>
    </header>
    <div class="panel cost-panel">
      <slot />
      <form class="cost-filter" @submit.prevent="load()">
        <label
          >开始日期<ConfirmedDateField
            time-zone="Asia/Shanghai"
            type="date"
            v-model="filters.from"
        /></label>
        <label
          >结束日期<ConfirmedDateField
            time-zone="Asia/Shanghai"
            type="date"
            v-model="filters.to"
            :min="filters.from"
        /></label>
        <label
          >{{ vehicle ? "费用项目" : "费用类别"
          }}<select v-model="filters.category">
            <option value="">全部</option>
            <option v-for="c in vehicle ? vehicleItems : categories" :key="c">
              {{ c }}
            </option>
          </select></label
        >
        <label class="cost-keyword"
          >关键词<input
            type="search"
            placeholder="搜索全部字段"
            maxlength="80"
            v-model.trim="filters.keyword"
        /></label>
        <button
          type="button"
          class="text-button more-toggle"
          :aria-expanded="advanced"
          @click="advanced = !advanced"
        >
          {{ advanced ? "收起筛选" : "更多筛选"
          }}{{ extraCount ? "（" + extraCount + "）" : ""
          }}<Icon name="down" :size="14" aria-hidden="true" />
        </button>
        <button class="primary" :disabled="loading">查询</button>
        <button
          class="text-button"
          type="button"
          @click="
            filters = blank();
            load();
          "
        >
          重置
        </button>
        <div class="extra-filter" v-show="advanced">
          <label
            >车牌号<input
              type="search"
              maxlength="16"
              v-model.trim="filters.plate"
              placeholder="输入车牌号"
          /></label>
          <label v-if="!vehicle"
            >费用项目<input
              type="search"
              maxlength="100"
              v-model.trim="filters.item"
              placeholder="输入费用项目"
          /></label>
          <label
            >部门<input
              type="search"
              maxlength="120"
              v-model.trim="filters.department"
              placeholder="输入部门"
          /></label>
          <label
            >经办人<input
              type="search"
              maxlength="128"
              v-model.trim="filters.editor"
              placeholder="输入姓名"
          /></label>
          <label
            >来源<select v-model="filters.source">
              <option value="">全部来源</option>
              <option value="trip">随车费用</option>
              <option value="manual">单独登记</option>
            </select></label
          >
          <label
            >备注<input
              type="search"
              maxlength="500"
              v-model.trim="filters.note"
              placeholder="输入备注内容"
          /></label>
          <div class="ranges">
            <div class="range" role="group" aria-label="金额（元）">
              金额（元）<span
                ><input
                  type="number"
                  aria-label="最低金额"
                  min="0"
                  step="0.01"
                  placeholder="最低金额"
                  v-model="filters.minAmount" />至<input
                  type="number"
                  aria-label="最高金额"
                  min="0"
                  step="0.01"
                  placeholder="最高金额"
                  v-model="filters.maxAmount"
              /></span>
            </div>
            <div class="range" role="group" aria-label="保养里程（公里）">
              保养里程（公里）<span
                ><input
                  type="number"
                  aria-label="最低里程"
                  min="0"
                  step="0.1"
                  placeholder="最低里程"
                  v-model="filters.minKm" />至<input
                  type="number"
                  aria-label="最高里程"
                  min="0"
                  step="0.1"
                  placeholder="最高里程"
                  v-model="filters.maxKm"
              /></span>
            </div>
            <div class="range" role="group" aria-label="下次保养日期">
              下次保养日期<span
                ><ConfirmedDateField
                  time-zone="Asia/Shanghai"
                  aria-label="保养开始日期"
                  type="date"
                  v-model="filters.serviceFrom" />至<ConfirmedDateField
                  time-zone="Asia/Shanghai"
                  aria-label="保养结束日期"
                  type="date"
                  :min="filters.serviceFrom"
                  v-model="filters.serviceTo"
              /></span>
            </div>
          </div>
        </div>
      </form>
      <div role="alert" v-if="error" class="cost-empty">{{ error }}</div>
      <template v-else-if="result">
        <div class="statistics">
          <div class="total">
            <span>支出合计 · {{ result.total }} 笔</span
            ><strong>{{ money(result.amount) }}</strong>
          </div>
          <div class="cost-groups" v-if="result.groups.length">
            <div v-for="g in result.groups" :key="g.label">
              <span>{{ g.label }} · {{ g.count }} 笔</span
              ><strong>{{ money(g.amount) }}</strong>
              <progress
                :value="g.amount"
                :max="result.amount || 1"
                :aria-label="g.label + '占比'"
              />
            </div>
          </div>
        </div>
        <div class="ledger-head">
          <h2>
            {{ vehicle ? "车辆费用明细" : "费用明细"
            }}<small>共 {{ result.total }} 笔</small>
          </h2>
          <button
            type="button"
            class="secondary"
            @click="showColumns = !showColumns"
            :aria-expanded="showColumns"
          >
            <svg
              width="16"
              height="16"
              viewBox="0 0 16 16"
              fill="none"
              stroke="currentColor"
              aria-hidden="true"
            >
              <rect x="1.5" y="2" width="13" height="12" rx="2" />
              <path d="M6 2v12m4-12v12" />
            </svg>
            显示字段
          </button>
        </div>
        <div
          v-if="showColumns"
          class="columns"
          role="group"
          aria-label="自定义显示字段"
        >
          <label v-for="key in order" :key="key">
            <input
              type="checkbox"
              v-model="selected"
              :value="key"
              :disabled="selected.length === 1 && selected.includes(key)"
            />{{ labels[key] }}
          </label>
          <div>
            <button
              type="button"
              class="text-button"
              @click="selected = [...order]"
            >
              全部显示
            </button>
            <button
              type="button"
              class="text-button"
              @click="selected = defaults()"
            >
              恢复默认
            </button>
          </div>
        </div>
        <div
          class="ledger"
          tabindex="0"
          role="region"
          aria-label="费用明细，可横向滚动"
        >
          <table>
            <thead>
              <tr>
                <th v-for="key in visible" scope="col" :key="key" :class="key">
                  {{ labels[key] }}
                </th>
                <th v-if="manage" scope="col" class="actions">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!result.items.length">
                <td
                  :colspan="visible.length + (manage ? 1 : 0)"
                  class="cost-empty"
                >
                  暂无匹配的费用记录
                </td>
              </tr>
              <tr v-for="r in result.items" :key="r.id">
                <td v-for="key in visible" :key="key" :class="key">
                  <span
                    v-if="key === 'category' || (key === 'plate' && r.plate)"
                    class="cost-tag"
                    >{{ cell(r, key) }}</span
                  >
                  <span v-else>{{ cell(r, key) }}</span>
                </td>
                <td v-if="manage" class="actions">
                  <button class="text-button" @click="edit(r)">更正</button>
                  <VehicleRemove
                    v-if="vehicle && admin"
                    section="car-costs"
                    :row="r"
                    :label="r.plate + ' · ' + r.item + ' ' + money(r.amount)"
                    @saved="load(1, false)"
                  />
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <footer v-if="result.page > 1 || result.hasNext">
          <button
            class="secondary"
            :disabled="result.page === 1 || loading"
            @click="load(result.page - 1, false)"
          >
            上一页
          </button>
          第 {{ result.page }} 页
          <button
            class="secondary"
            :disabled="!result.hasNext || loading"
            @click="load(result.page + 1, false)"
          >
            下一页
          </button>
        </footer>
      </template>
      <div role="status" v-else class="cost-empty">正在加载…</div>
    </div>
    <ExpenseForm
      v-if="editing"
      :vehicle="!!vehicle"
      :row="target"
      @close="editing = false"
      @saved="saved"
    />
  </section>
</template>
<style scoped>
.cost-page {
  width: 100%;
  max-width: 1440px;
  margin-inline: auto;
  container-type: inline-size;
}
.page-heading,
.cost-filter,
footer,
.primary {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.page-heading h1 {
  margin: 0;
}
.page-heading p {
  margin-top: 6px;
}
.cost-panel {
  padding: 0 clamp(16px, 2.2cqw, 28px);
}
.cost-filter {
  padding: 20px 0;
  align-items: end;
}
.cost-filter label,
.range {
  margin: 0;
  display: grid;
  gap: 7px;
  color: var(--text-secondary);
  font-size: 13px;
  max-width: 100%;
}
.cost-filter input,
.cost-filter select {
  width: 100%;
  min-width: 0;
  height: 40px;
}
.cost-filter button {
  height: 40px;
}
.cost-keyword {
  flex: 1 1 200px;
  max-width: 300px !important;
}
.statistics {
  display: flex;
  flex-wrap: wrap;
  gap: 20px;
  margin-bottom: 22px;
}
.total {
  display: grid;
  gap: 10px;
  align-content: center;
  padding: 20px;
  min-width: 215px;
  color: var(--brand);
  background: var(--brand-soft);
  border-radius: 12px;
}
.total strong {
  font-size: 23px;
  overflow-wrap: anywhere;
}
.cost-groups {
  display: grid;
  flex: 1 1 360px;
  align-items: center;
  grid-template-columns: repeat(auto-fit, minmax(min(165px, 100%), 1fr));
  gap: 14px;
}
.cost-groups div {
  display: grid;
  gap: 5px;
  font-variant-numeric: tabular-nums;
}
.cost-groups span {
  color: var(--text-secondary);
  font-size: 13px;
}
progress {
  width: 100%;
  appearance: none;
  height: 6px;
  border: 0;
  border-radius: 3px;
  overflow: hidden;
  background: var(--surface-muted);
  accent-color: var(--brand);
}
progress::-webkit-progress-bar {
  background: var(--surface-muted);
}
progress::-webkit-progress-value {
  background: var(--brand);
  border-radius: 3px;
}
progress::-moz-progress-bar {
  background: var(--brand);
}
.more-toggle[aria-expanded="true"] svg {
  transform: rotate(180deg);
}
.more-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.extra-filter,
.columns {
  background: var(--surface-muted);
  padding: 16px;
  border: 1px solid var(--line);
  border-radius: 10px;
  gap: 14px;
}
.extra-filter {
  width: 100%;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(154px, 100%), 1fr));
}
.range {
  font-weight: 600;
}
.extra-filter label,
.range {
  min-width: 0;
}
.ranges {
  grid-column: 1/-1;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(326px, 100%), 1fr));
  gap: 14px;
}
.ranges span {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
  align-items: center;
  gap: 8px;
}
.ledger-head,
.ledger-head h2,
.ledger-head button,
.columns,
.columns label {
  display: flex;
  align-items: center;
}
.ledger-head {
  justify-content: space-between;
  padding: 16px 0 12px;
  border-top: 1px solid var(--line);
  gap: 10px;
  flex-wrap: wrap;
}
.ledger-head h2 {
  margin: 0;
  gap: 12px;
  font-size: 17px;
  color: var(--ink);
}
.ledger-head small {
  font-size: 13px;
  font-weight: 400;
  color: var(--text-secondary);
}
.ledger-head button {
  gap: 6px;
  min-height: 34px;
  padding: 6px 12px;
}
.columns {
  margin-bottom: 12px;
  flex-wrap: wrap;
  gap: 12px 20px;
}
.columns label {
  flex-direction: row;
  gap: 7px;
  margin: 0;
  font-size: 14px;
  cursor: pointer;
}
.columns input[type="checkbox"] {
  width: 16px;
  height: 16px;
  min-height: 0;
  margin: 0;
  accent-color: var(--brand);
}
.columns div {
  margin-left: auto;
}
.ledger {
  overflow: auto;
  max-height: 62vh;
  margin-bottom: 20px;
  border: 1px solid var(--line);
  border-radius: 10px;
}
.ledger table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  font-size: 14px;
  font-variant-numeric: tabular-nums;
}
.ledger :is(th, td) {
  background: var(--surface);
  text-align: left;
  padding: 14px 12px;
  white-space: nowrap;
  line-height: 1.55;
  vertical-align: middle;
}
.ledger th {
  position: sticky;
  top: 0;
  z-index: 2;
  background: var(--surface-muted);
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 600;
  padding-block: 12px;
}
.ledger td {
  border-top: 1px solid var(--line);
}
.ledger tr:hover td {
  background: var(--brand-soft);
}
.ledger :is(th, td):first-child:not([colspan]) {
  position: sticky;
  left: 0;
  z-index: 1;
  border-right: 1px solid var(--line);
}
.ledger :is(th, td).actions {
  position: sticky;
  right: 0;
  z-index: 1;
  text-align: center;
  border-left: 1px solid var(--line);
  width: 76px;
  padding: 6px 10px;
}
.ledger tr th:first-child,
.ledger tr th.actions {
  z-index: 3;
}
.ledger :is(.amount, .odometer) {
  text-align: right;
}
.ledger td.amount {
  font-weight: 650;
  font-size: 15px;
}
.ledger td:is(.item, .department, .editor, .note) {
  min-width: 108px;
  max-width: 240px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.ledger td.item {
  min-width: 116px;
}
.ledger td.note {
  min-width: 145px;
  color: var(--text-secondary);
}
.ledger td.cost-empty {
  text-align: center;
  padding-block: 44px;
}
.cost-tag {
  color: var(--brand);
  background: var(--brand-soft);
  border-radius: 6px;
  padding: 4px 8px;
  font-size: 13px;
  display: inline-block;
}
footer {
  justify-content: end;
  padding: 16px 0;
}
.cost-empty {
  text-align: center;
  padding: 56px 0;
  color: var(--text-secondary);
}
@container (max-width:620px) {
  .ledger :is(th, td):first-child:not([colspan]),
  .ledger :is(th, td).actions {
    left: auto;
    right: auto;
  }
  .ledger :is(th, td) {
    padding-inline: 10px;
  }
  .extra-filter {
    padding: 10px;
  }
  .total {
    width: 100%;
  }
  .cost-filter label {
    flex: 1 1 140px;
  }
}
</style>

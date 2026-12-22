<script setup lang="ts">
import { computed, ref, onMounted } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { api, can, query } from "./api";
import { money, categories, vehicleItems, type Expense } from "./expenses";
import ExpenseForm from "./ExpenseForm.vue";
/** 车辆管理显示车费明细；独立费用菜单展示获授权的全部分类。 */
const props = defineProps<{ vehicle?: boolean }>();
const manage = computed(() =>
  can(props.vehicle ? "PLATFORM.VEHICLE_MANAGE" : "PLATFORM.EXPENSE_MANAGE"),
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
const blank = () => ({ keyword: "", from: "", to: "", category: "" });
const filters = ref(blank());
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
      <button v-if="manage" class="primary" @click="edit()">
        <Icon name="plus" :size="16" />{{
          vehicle ? "登记费用或保养" : "登记费用"
        }}
      </button>
    </header>
    <div class="panel cost-panel">
      <slot />
      <form class="cost-filter" @submit.prevent="load()">
        <label>开始日期<input type="date" v-model="filters.from" /></label>
        <label
          >结束日期<input type="date" v-model="filters.to" :min="filters.from"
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
            placeholder="部门、项目、车牌或备注"
            maxlength="80"
            v-model.trim="filters.keyword"
        /></label>
        <button class="secondary" :disabled="loading">查询</button
        ><button
          class="text-button"
          type="button"
          @click="
            filters = blank();
            load();
          "
        >
          重置
        </button>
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
        <div v-if="!result.items.length" class="cost-empty">
          暂无匹配的费用记录
        </div>
        <article class="cost-line" v-for="r in result.items" :key="r.id">
          <time>{{ r.occurredOn }}</time>
          <div>
            <strong>{{ r.item }}</strong>
            <span class="cost-tag">{{ r.plate || r.category }}</span>
            <span v-if="r.tripId" class="cost-tag">随车费用</span>
            <p>{{ r.department }} · 经办人 {{ r.editor }}</p>
            <p v-if="r.odometer != null || r.nextService">
              {{ r.odometer != null ? r.odometer + " 公里　" : ""
              }}{{ r.nextService ? "下次保养 " + r.nextService : "" }}
            </p>
            <p v-if="r.note">{{ r.note }}</p>
          </div>
          <strong class="amt">{{ money(r.amount) }}</strong>
          <button v-if="manage" class="text-button" @click="edit(r)">
            更正
          </button>
        </article>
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
.cost-filter label {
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
.cost-groups span,
.cost-line p,
time {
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
.cost-line {
  display: grid;
  grid-template-columns: 105px minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 14px;
  border-top: 1px solid var(--line);
  padding: 17px 0;
  overflow-wrap: anywhere;
}
.cost-tag {
  color: var(--brand);
  background: var(--brand-soft);
  border-radius: 5px;
  padding: 3px 7px;
  font-size: 12px;
  display: inline-block;
  margin-inline-start: 7px;
}
.cost-line p {
  margin: 6px 0 0;
}
footer {
  justify-content: end;
  padding: 16px 0;
}
.amt {
  font-size: 16px;
  font-variant-numeric: tabular-nums;
}
.cost-empty {
  text-align: center;
  padding: 56px 0;
  color: var(--text-secondary);
}
@container (max-width:620px) {
  .cost-line {
    grid-template-columns: 1fr auto;
  }
  .cost-line time,
  .cost-line div {
    grid-column: 1/-1;
  }
  .total {
    width: 100%;
  }
  .cost-filter label {
    flex: 1 1 140px;
  }
}
</style>

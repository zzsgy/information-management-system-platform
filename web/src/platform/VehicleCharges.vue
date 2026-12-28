<script setup lang="ts">
import { computed, nextTick, ref } from "vue";
import { vehicleItems, money } from "./expenses";
import { chargeTotal, type TripCharge } from "./vehicleCosts";

/** 收车允许零笔费用，专用费用表至少保留一行。 */
defineProps<{ standalone?: boolean }>();
const costs = defineModel<TripCharge[]>({ required: true });
const body = ref<HTMLTableSectionElement>();
/** 新行还没填写时先计零，提交仍要求逐行填写实际金额。 */
const total = computed(() =>
  chargeTotal(costs.value.map(({ amount }) => ({ amount: amount || "0" }))),
);
/** 新增后把焦点留在新行，长清单不需要滚回顶部。 */
async function add() {
  costs.value.push({ item: "加油", amount: "", note: "" });
  await nextTick();
  body.value
    ?.querySelectorAll("select")
    .item(costs.value.length - 1)
    ?.focus();
}
</script>
<template>
  <section
    class="trip-charges"
    :aria-label="standalone ? '费用明细' : '随车费用'"
  >
    <header>
      <strong>{{ standalone ? "费用明细" : "随车费用" }}</strong
      ><span>{{ costs.length }} 笔</span>
    </header>
    <table v-if="costs.length">
      <colgroup>
        <col class="kind" />
        <col class="amount" />
        <col />
        <col class="remove" />
      </colgroup>
      <thead>
        <tr>
          <th scope="col">费用项目</th>
          <th scope="col">金额（元）</th>
          <th scope="col">备注</th>
          <th scope="col">操作</th>
        </tr>
      </thead>
      <tbody ref="body">
        <template v-for="(line, index) in costs" :key="index">
          <tr>
            <td>
              <select aria-label="费用项目" v-model="line.item">
                <option v-for="item in vehicleItems" :key="item">
                  {{ item }}
                </option>
              </select>
            </td>
            <td>
              <input
                aria-label="金额（元）"
                v-model.trim="line.amount"
                inputmode="decimal"
                required
                maxlength="13"
                placeholder="0.00"
              />
            </td>
            <td>
              <input
                aria-label="备注"
                v-model.trim="line.note"
                maxlength="500"
                :placeholder="line.item === '保养' ? '保养内容' : '选填'"
              />
            </td>
            <td>
              <button
                type="button"
                class="text-button"
                :aria-label="'删除第' + (index + 1) + '笔费用'"
                :disabled="standalone && costs.length === 1"
                @click="costs.splice(index, 1)"
              >
                删除
              </button>
            </td>
          </tr>
          <tr v-if="standalone && line.item === '保养'">
            <td colspan="4">
              <slot name="maintenance" :line="line" :index="index" />
            </td>
          </tr>
        </template>
      </tbody>
    </table>
    <small v-else>未产生费用可直接提交</small>
    <footer>
      <button
        type="button"
        class="secondary"
        :disabled="costs.length >= 50"
        @click="add"
      >
        ＋ 新增费用
      </button>
      <strong aria-live="polite">{{
        total == null ? "请核对金额，最多两位小数" : "合计 " + money(total)
      }}</strong>
    </footer>
  </section>
</template>
<style scoped>
.trip-charges {
  min-width: 0;
  display: grid;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}
.trip-charges :is(header, footer) {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.trip-charges header span,
.trip-charges small {
  font-size: 13px;
  color: var(--text-secondary);
}
.trip-charges table {
  border-collapse: collapse;
  table-layout: fixed;
  width: 100%;
  min-width: 0;
}
.kind {
  width: 24%;
}
.amount {
  width: 22%;
}
.remove {
  width: 52px;
}
.trip-charges :is(th, td) {
  padding: 5px;
  text-align: left;
  border: 0;
  white-space: normal;
}
.trip-charges th {
  font-size: 12px;
  color: var(--text-secondary);
  background: var(--surface-muted);
  padding-block: 9px;
}
.trip-charges td :is(input, select) {
  box-sizing: border-box;
  min-width: 0;
  width: 100%;
  height: 38px;
  padding: 6px 8px;
  font-size: 13px;
}
.trip-charges td button {
  color: var(--danger);
  padding: 6px 0;
  font-size: 13px;
  white-space: nowrap;
}
.trip-charges footer {
  justify-content: space-between;
}
.trip-charges footer strong {
  font-size: 15px;
  color: var(--brand);
  font-variant-numeric: tabular-nums;
}
@media (max-width: 580px) {
  .trip-charges :is(th, td) {
    padding: 5px 2px;
  }
  .kind {
    width: 30%;
  }
  .amount {
    width: 26%;
  }
  .remove {
    width: 34px;
  }
  .trip-charges td :is(input, select) {
    padding: 4px;
    font-size: 12px;
  }
}
</style>

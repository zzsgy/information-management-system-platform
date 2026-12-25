<script setup lang="ts">
import { computed } from "vue";
import { vehicleItems, money } from "./expenses";
import { chargeTotal, type TripCharge } from "./vehicleCosts";

/** 行数据由收车表单持有，取消时一并丢弃。 */
const costs = defineModel<TripCharge[]>({ required: true });
/** 草稿合计只供预览，实际入账金额由服务器按行检查。 */
const total = computed(() => chargeTotal(costs.value));
</script>
<template>
  <section class="trip-charges" aria-label="随车费用">
    <header>
      <strong>随车费用</strong>
      <button
        type="button"
        class="secondary"
        :disabled="costs.length >= 50"
        @click="costs.push({ item: '加油', amount: '', note: '' })"
      >
        ＋ 新增费用
      </button>
    </header>
    <div v-for="(line, index) in costs" :key="index" class="charge-line">
      <label
        >项目<select v-model="line.item">
          <option v-for="item in vehicleItems" :key="item">{{ item }}</option>
        </select></label
      >
      <label
        >金额（元）<input
          v-model.trim="line.amount"
          inputmode="decimal"
          maxlength="13"
          placeholder="0.00"
          required
      /></label>
      <label class="note"
        >备注<input v-model.trim="line.note" maxlength="500" placeholder="选填"
      /></label>
      <button
        type="button"
        class="text-button"
        :aria-label="'删除第' + (index + 1) + '笔费用'"
        @click="costs.splice(index, 1)"
      >
        删除
      </button>
    </div>
    <footer>
      <span>{{
        costs.length ? costs.length + " 笔费用" : "本次未发生费用可直接提交"
      }}</span>
      <strong aria-live="polite">{{
        total == null ? "请核对金额，最多两位小数" : "合计 " + money(total)
      }}</strong>
    </footer>
  </section>
</template>
<style scoped>
.trip-charges {
  display: grid;
  gap: 12px;
  border-top: 1px solid var(--line);
  padding-top: 14px;
}
.trip-charges :is(header, footer) {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.charge-line {
  display: grid;
  grid-template-columns:
    minmax(104px, 1fr) minmax(110px, 1fr) minmax(0, 1.5fr)
    auto;
  align-items: end;
  gap: 10px;
}
.charge-line button {
  color: var(--danger);
  min-height: 40px;
}
.trip-charges footer {
  font-size: 13px;
  color: var(--text-secondary);
  background: var(--surface-muted);
  border-radius: 8px;
  padding: 12px;
}
.trip-charges footer strong {
  font-size: 15px;
  color: var(--brand);
  font-variant-numeric: tabular-nums;
}
@media (max-width: 580px) {
  .charge-line {
    grid-template-columns: 1fr 1fr auto;
    border-bottom: 1px solid var(--line);
    padding-bottom: 12px;
  }
  .charge-line .note {
    grid-column: 1/3;
    grid-row: 2;
  }
  .charge-line button {
    grid-row: 2;
  }
}
</style>

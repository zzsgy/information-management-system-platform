<script setup lang="ts">
import { computed } from "vue";
import { dateTime } from "./api";
import { statuses, type CarChoice } from "./vehicleFlow";

/** 同一车只显示当前或最早一笔未完成调度，敏感字段由服务端裁剪。 */
const props = defineProps<{ cars: CarChoice[]; error: string }>();
const available = computed(
  () => props.cars.filter((v) => v.status === "ACTIVE").length,
);
const alerts = computed(
  () =>
    props.cars.filter(
      (v) => v.status === "OVERDUE" || v.status === "LATE_START",
    ).length,
);
</script>
<template>
  <section class="fleet" aria-label="车辆状态">
    <header>
      <strong>车辆状态</strong
      ><span>共 {{ cars.length }} 辆 · 可调度 {{ available }} 辆</span
      ><b v-if="alerts">超时 {{ alerts }} 辆</b>
    </header>
    <p v-if="error" role="alert">{{ error }}</p>
    <div v-else-if="cars.length" class="fleet-grid">
      <article
        v-for="v in cars"
        :key="v.plate"
        class="fleet-card"
        :class="[v.status, { late: v.status === 'OVERDUE' }]"
      >
        <div class="title">
          <strong>{{ v.plate }}</strong
          ><b>{{ statuses[v.status] }}</b>
        </div>
        <span>{{ v.model }} · {{ v.seats }} 座</span>
        <div class="route" v-if="v.endsAt">
          <strong
            >{{ v.rider }}<span aria-hidden="true"> → </span
            >{{ v.destination }}</strong
          >
          <span>预计收车　{{ dateTime(v.endsAt) }}</span>
        </div>
      </article>
    </div>
    <small v-else>尚未登记车辆</small>
  </section>
</template>
<style scoped>
.fleet {
  padding: 18px 0;
  border-bottom: 1px solid var(--line);
}
.fleet header,
.title {
  display: flex;
  gap: 8px 14px;
  align-items: center;
  flex-wrap: wrap;
}
.fleet header {
  margin-bottom: 12px;
}
.fleet header b {
  font-size: 13px;
  color: var(--danger);
}
.fleet span {
  font-size: 13px;
  color: var(--text-secondary);
}
.fleet-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(268px, 100%), 1fr));
  gap: 12px;
  max-height: 325px;
  overflow: auto;
}
.fleet-card {
  --tone: var(--text-secondary);
  background: color-mix(in srgb, var(--tone) 10%, var(--surface));
  border: 1px solid color-mix(in srgb, var(--tone) 28%, var(--surface));
  border-radius: 12px;
  padding: 15px 16px;
  display: grid;
  gap: 7px;
  overflow-wrap: anywhere;
  align-content: start;
}
.title {
  justify-content: space-between;
}
.title strong {
  font-size: 17px;
  letter-spacing: 0.04em;
}
.title b {
  padding: 4px 9px;
  border-radius: 7px;
  font-size: 12px;
  color: white;
  background: var(--tone);
  white-space: nowrap;
}
.route {
  display: grid;
  gap: 6px;
  font-size: 14px;
  border-top: 1px solid color-mix(in srgb, var(--tone) 22%, transparent);
  padding-top: 9px;
  margin-top: 3px;
}
.route strong span {
  color: var(--ink);
  padding: 0 5px;
}
.fleet-card.ACTIVE {
  --tone: #19784e;
  background: color-mix(in srgb, #33c878 13%, var(--surface));
}
.BOOKED,
.BUSY {
  --tone: #2562b6;
}
.OUT {
  --tone: #7344b2;
}
.REVIEW {
  --tone: #13727b;
}
.LATE_START {
  --tone: #a55208;
  background: color-mix(in srgb, #ffa927 21%, var(--surface));
}
.OVERDUE {
  --tone: #b92939;
  background: color-mix(in srgb, #f24253 16%, var(--surface));
}
.SERVICE,
.INACTIVE {
  --tone: #586679;
}
</style>

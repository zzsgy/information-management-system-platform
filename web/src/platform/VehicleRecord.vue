<script setup lang="ts">
import { computed } from "vue";
import { dateTime } from "./api";
import { money } from "./expenses";
import { actions, issueLabel, stages, titles, type Trip } from "./vehicleFlow";

/** 单据摘要按用车、时段、里程、费用分栏。未授权字段不生成占位金额。 */
const props = defineProps<{ row: Trip; late: boolean; focused: boolean }>();
const total = computed(
  () =>
    props.row.costs?.reduce((sum, c) => sum + Math.round(c.amount * 100), 0) ??
    0,
);
/** 拆分时段，一天内只需显示一次日期。 */
function period(start: string, end: string) {
  const a = dateTime(start),
    b = dateTime(end);
  return a + " 至 " + (a.slice(0, -5) === b.slice(0, -5) ? b.slice(-5) : b);
}
</script>
<template>
  <section class="trip-record">
    <header>
      <div class="office-heading">
        <b v-if="row.plate" class="plate">{{ row.plate }}</b>
        <strong>{{ row.destination }}</strong>
        <span class="office-tag" :class="{ quiet: !actions[row.stage] }">{{
          stages[row.stage]
        }}</span>
        <span v-if="row.direct" class="office-tag quiet">直接派车</span>
        <span v-if="late" class="late">逾期未归</span>
        <span v-if="row.differences?.length" class="late">信息偏差</span>
      </div>
      <div class="office-actions"><slot /></div>
    </header>
    <div class="travel-log">
      <div>
        <small>用车人 · 部门</small
        ><b>{{ row.rider || row.applicant }} · {{ row.department }}</b
        ><span>乘车 {{ row.passengers }} 人</span>
      </div>
      <div>
        <small>驾驶员</small><b>{{ row.driver || "待安排" }}</b>
      </div>
      <div class="period">
        <small>计划用车时间</small><b>{{ period(row.startsAt, row.endsAt) }}</b>
        <span v-if="row.departedAt"
          >实际
          {{
            row.arrivedAt || row.returnedAt
              ? period(row.departedAt, (row.arrivedAt || row.returnedAt)!)
              : dateTime(row.departedAt) + " 出车"
          }}</span
        >
        <span v-else-if="row.returnedAt"
          >{{ dateTime(row.returnedAt) }} 归还</span
        >
      </div>
      <div>
        <small>行驶里程</small
        ><b>{{ row.distance == null ? "—" : row.distance + " 公里" }}</b
        ><span v-if="row.outKm != null"
          >{{ row.outKm }} → {{ row.inKm ?? "待回厂" }}</span
        >
      </div>
      <div v-if="row.costs">
        <small>随车费用</small><b class="amount">{{ money(total / 100) }}</b
        ><span>{{ row.costs.length }} 笔</span>
      </div>
    </div>
    <div class="purpose"><span>出车事宜</span>{{ row.purpose }}</div>
    <div v-if="row.reason" class="purpose">
      <span>驳回原因</span>{{ row.reason }}
    </div>
    <details :open="focused">
      <summary>行程详情与办理记录</summary>
      <div class="detail-body">
        <section>
          <h4>行程信息</h4>
          <dl>
            <dt>申请人</dt>
            <dd>{{ row.applicant }}</dd>
            <template v-if="row.dispatchNote"
              ><dt>调度备注</dt>
              <dd>{{ row.dispatchNote }}</dd></template
            >
            <template v-if="row.departedAt"
              ><dt>出车检查</dt>
              <dd>
                {{ row.carCheck }} · {{ row.cleanCheck }} {{ row.checkNote }}
              </dd></template
            >
            <template v-if="row.parking"
              ><dt>停放位置</dt>
              <dd>{{ row.parking }}</dd>
              <dt>回厂车况</dt>
              <dd>{{ row.returnCheck }}</dd></template
            >
            <template v-if="row.checkedAt && row.differences"
              ><dt>主管核对</dt>
              <dd>
                {{
                  row.differences.length
                    ? row.differences
                        .map((key) => issueLabel(row, key))
                        .join("、")
                    : "相关信息核对无误"
                }}
                {{ row.differenceNote }}
              </dd></template
            >
          </dl>
        </section>
        <section v-if="row.costs">
          <h4>费用明细 · {{ row.costs.length }} 笔</h4>
          <p v-if="!row.costs.length">暂无随车费用</p>
          <div v-for="cost in row.costs" :key="cost.id" class="charge">
            <span>{{ cost.item }}</span
            ><span>{{ cost.note }}</span
            ><b>{{ money(cost.amount) }}</b>
          </div>
        </section>
        <section>
          <h4>办理记录</h4>
          <p v-if="!row.events.length">暂无办理记录</p>
          <div class="event" v-for="(event, index) in row.events" :key="index">
            <time>{{ dateTime(event.createdAt) }}</time
            ><b>{{ event.name }}</b> {{ titles[event.action] }}
          </div>
        </section>
      </div>
    </details>
  </section>
</template>
<style scoped>
.trip-record {
  container-type: inline-size;
  display: grid;
  gap: 13px;
  width: 100%;
  min-width: 0;
  font-size: 14px;
  line-height: 1.55;
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}
.trip-record header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.plate {
  padding: 3px 9px;
  border: 1px solid var(--line);
  border-radius: 6px;
  color: var(--brand);
  letter-spacing: 0.03em;
}
.late {
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 12px;
  border-radius: 5px;
  padding: 4px 8px;
}
.travel-log {
  display: grid;
  grid-template-columns:
    minmax(0, 1.4fr) minmax(0, 1fr) minmax(0, 2.1fr)
    minmax(0, 1.1fr) minmax(0, 1fr);
  background: var(--surface-muted);
  padding: 14px 0;
  border-radius: 10px;
}
.travel-log > div {
  display: grid;
  align-content: start;
  padding: 0 18px;
  gap: 3px;
}
.travel-log > div + div {
  border-left: 1px solid var(--line);
}
.travel-log small,
.travel-log span,
.purpose span,
.trip-record dt,
.detail-body p,
time {
  color: var(--text-secondary);
  font-size: 13px;
}
.amount,
summary {
  color: var(--brand);
}
.purpose {
  display: flex;
  gap: 14px;
  align-items: baseline;
  white-space: pre-wrap;
}
.purpose span {
  flex: none;
}
summary {
  font-size: 13px;
  cursor: pointer;
  width: fit-content;
}
.detail-body {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 290px), 1fr));
  padding-top: 14px;
  gap: 22px;
  font-size: 13px;
}
h4 {
  margin: 0 0 10px;
  font-size: 14px;
}
dl,
.charge {
  margin: 0;
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 6px 16px;
}
dd {
  margin: 0;
  white-space: pre-wrap;
}
.charge {
  grid-template-columns: auto 1fr auto;
  padding: 6px 0;
  border-bottom: 1px solid var(--line);
}
.event {
  display: flex;
  gap: 4px 10px;
  flex-wrap: wrap;
  margin-bottom: 6px;
}
@container (max-width:990px) {
  .travel-log {
    grid-template-columns: repeat(4, 1fr);
    gap: 12px;
  }
  .travel-log .period {
    grid-column: 1/-1;
    grid-row: 1;
  }
  .travel-log > div + div {
    border: none;
  }
}
@container (max-width:580px) {
  .travel-log {
    grid-template-columns: repeat(2, 1fr);
  }
  .travel-log > div {
    padding: 0 12px;
  }
  .trip-record .office-actions {
    gap: 6px;
  }
  .detail-body {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>

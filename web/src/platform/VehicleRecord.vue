<script setup lang="ts">
import { computed, ref } from "vue";
import { dateTime } from "./api";
import { money } from "./expenses";
import { actions, issueLabel, stages, titles, type Trip } from "./vehicleFlow";

/** 单据摘要按用车、时段、里程、费用分栏。未授权字段不生成占位金额。 */
const props = defineProps<{ row: Trip; late: boolean; focused: boolean }>();
/** 展开详情不触发办理，消息直达时默认展开。 */
const expanded = ref(props.focused);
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
    <div class="travel-log" :class="{ restricted: !row.costs }">
      <div class="vehicle">
        <button
          type="button"
          class="plate"
          :aria-expanded="expanded"
          :aria-controls="'trip-' + row.id"
          :title="expanded ? '收起行程详情' : '展开行程详情'"
          @click="expanded = !expanded"
        >
          {{ row.plate || (row.dispatchNo ? "派车已撤销" : "用车申请") }}
          <svg
            width="15"
            height="15"
            viewBox="0 0 16 16"
            fill="none"
            stroke="currentColor"
            stroke-width="1.6"
            aria-hidden="true"
          >
            <path d="M3 6l5 5 5-5" />
          </svg>
        </button>
        <div class="badges">
          <span class="office-tag" :class="{ quiet: !actions[row.stage] }">{{
            stages[row.stage]
          }}</span>
          <span class="office-tag quiet">{{
            row.direct ? "直接派车" : "申请用车"
          }}</span>
          <span v-if="late" class="late">逾期未归</span>
          <span v-if="row.differences?.length" class="late">信息偏差</span>
        </div>
      </div>
      <div class="route">
        <small>用车人 · 部门</small>
        <b
          >{{ row.rider || row.applicant
          }}<span v-if="row.department"> · {{ row.department }}</span></b
        >
      </div>
      <div class="destination">
        <small>目的地</small>
        <b
          ><span class="arrow" aria-hidden="true">→ </span
          >{{ row.destination }}</b
        >
      </div>
      <div class="period">
        <small>实际用车时间</small>
        <span
          ><span class="stamp">出</span
          ><time v-if="row.departedAt">{{
            dateTime(row.departedAt)
          }}</time></span
        >
        <span
          ><span class="stamp">收</span
          ><time v-if="row.arrivedAt || row.returnedAt">{{
            dateTime((row.arrivedAt || row.returnedAt)!)
          }}</time></span
        >
      </div>
      <div>
        <small>行驶里程</small
        ><b>{{ row.distance == null ? "—" : row.distance + " 公里" }}</b>
      </div>
      <div v-if="row.costs">
        <small>随车费用</small><b class="amount">{{ money(total / 100) }}</b>
      </div>
      <div>
        <small>驾驶员</small><b>{{ row.driver || "待安排" }}</b>
      </div>
      <div class="office-actions"><slot /></div>
    </div>
    <div v-if="expanded" :id="'trip-' + row.id" class="detail-body">
      <section>
        <h4>行程详情</h4>
        <div class="office-actions"><slot name="corrections" /></div>
        <dl>
          <template v-if="row.dispatchNo"
            ><dt>派车单号</dt>
            <dd>{{ row.dispatchNo }}</dd></template
          >
          <dt>计划用车</dt>
          <dd>{{ period(row.startsAt, row.endsAt) }}</dd>
          <dt>用车人数</dt>
          <dd>{{ row.passengers }} 人</dd>
          <dt>出车事宜</dt>
          <dd>{{ row.purpose }}</dd>
          <template v-if="row.reason"
            ><dt>驳回原因</dt>
            <dd>{{ row.reason }}</dd></template
          >
          <template v-if="row.outKm != null"
            ><dt>里程读数</dt>
            <dd>{{ row.outKm }} → {{ row.inKm ?? "待回厂" }} 公里</dd></template
          >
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
          ><b>{{ event.name }}</b>
          {{ event.action === "amend" ? "更正行程" : titles[event.action] }}
        </div>
      </section>
    </div>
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
.travel-log {
  display: grid;
  grid-template-columns:
    minmax(143px, 1.14fr) 1.18fr 1.1fr minmax(164px, 1.3fr)
    0.8fr 0.8fr 0.72fr minmax(95px, auto);
  gap: 12px;
  align-items: center;
}
.travel-log.restricted {
  grid-template-columns:
    minmax(143px, 1.14fr) 1.2fr 1.12fr minmax(164px, 1.3fr)
    0.8fr 0.72fr minmax(95px, auto);
}
.travel-log > div {
  display: grid;
  min-width: 0;
  gap: 5px;
  align-content: start;
}
.travel-log .office-actions {
  display: flex;
  justify-content: flex-end;
  gap: 7px;
  max-width: 214px;
}
.office-actions :deep(button) {
  min-height: 32px;
  padding: 5px 10px;
  font-size: 13px;
}
.vehicle .plate {
  display: inline-flex;
  align-items: center;
  justify-self: start;
  gap: 7px;
  font-size: 15px;
  font-weight: 700;
  color: var(--brand);
  background: var(--brand-soft);
  padding: 5px 10px;
  border-radius: 7px;
  border: 1px solid transparent;
  cursor: pointer;
}
.plate:is(:hover, :focus-visible, [aria-expanded="true"]) {
  border-color: var(--brand);
}
.plate[aria-expanded="true"] svg {
  transform: rotate(180deg);
}
.badges {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.badges span {
  font-size: 12px;
  border-radius: 5px;
  padding: 3px 5px;
  white-space: nowrap;
}
.late {
  color: var(--danger);
  background: var(--danger-soft);
}
.travel-log small,
.trip-record dt,
.detail-body p,
.event time {
  color: var(--text-secondary);
  font-size: 13px;
}
.period {
  font-size: 13px;
}
.period > span {
  display: flex;
  align-items: center;
  gap: 6px;
  min-height: 20px;
}
.stamp {
  font-size: 11px;
  background: var(--surface-muted);
  color: var(--text-secondary);
  border-radius: 4px;
  padding: 0 4px;
}
.amount,
.arrow {
  color: var(--brand);
}
.detail-body {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 290px), 1fr));
  padding: 18px 20px;
  gap: 24px;
  font-size: 13px;
  background: var(--surface-muted);
  border-radius: 10px;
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
@container (max-width:1240px) {
  .travel-log .office-actions {
    max-width: 98px;
  }
}
@container (max-width:1060px) {
  .travel-log,
  .travel-log.restricted {
    grid-template-columns: 1.1fr 1fr 1fr 1.1fr;
    gap: 16px;
  }
  .travel-log .office-actions {
    max-width: none;
    grid-column-end: -1;
  }
}
@container (max-width:720px) {
  .travel-log,
  .travel-log.restricted {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 14px;
  }
  .travel-log .vehicle,
  .travel-log .office-actions,
  .period {
    grid-column: 1/-1;
  }
  .travel-log .vehicle {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 10px;
  }
  .travel-log .office-actions {
    justify-content: start;
  }
  .detail-body {
    grid-template-columns: minmax(0, 1fr);
    padding: 14px;
  }
}
</style>

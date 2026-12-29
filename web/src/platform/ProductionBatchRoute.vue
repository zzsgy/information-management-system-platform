<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { loadTemplate, type TemplateStep } from "./productionTemplates";
import { processLabel } from "./productionStandards";

/** 建批时用所选产品的当前版本，查阅批次时只用建批时保存的路线。 */
const props = defineProps<{ route: string; version?: number | null; owner?: string; specification?: string }>();
const emit = defineEmits<{ loaded: [route: string] }>();
const steps = ref<TemplateStep[]>([]);
const index = ref(0), retry = ref(0), error = ref("");
const step = computed(() => steps.value[index.value]);
const stepCount = computed(() => steps.value.reduce((sum, s) => sum + s.operations.length, 0));
const records = computed(() => step.value?.forms.flatMap(f => f.metrics) || []);
const operations = computed(() => step.value?.operations.map(o => ({
  ...o, items: records.value.filter(m => m.operationCode === o.code),
})) || []);
const separate = computed(() => step.value?.forms.filter(f => f.testPoints.length || !step.value.operations.length) || []);

watch([() => props.route, retry], async ([code], _, onCleanup) => {
  // 快速切换产品时不让前一条路线的回包替换当前预览。
  let current = true;
  onCleanup(() => current = false);
  steps.value = [];
  index.value = 0;
  error.value = "";
  emit("loaded", "");
  try {
    const items = await loadTemplate(code, true);
    if (!current) return;
    if (!items.length) throw Error("本版本没有生产工序，请核对产品工艺。");
    steps.value = items;
    emit("loaded", code);
  } catch (e) {
    if (current) error.value = (e as Error).message;
  }
}, { immediate: true });
</script>

<template>
  <section class="br-panel pr-span" aria-label="本批生产工艺">
    <div v-if="error" class="pr-error" role="alert">
      {{ error }} <button type="button" class="text-button" @click="retry++">重新读取工艺</button>
    </div>
    <p v-else-if="!step" role="status">正在读取生产工艺…</p>
    <template v-else>
      <div class="br-head">
        <div class="pr-actions"><h3>本批生产工艺</h3><span v-if="version" class="pr-pill">V{{ version }}</span>
          <span>{{ steps.length }} 道工序<template v-if="stepCount"> · {{ stepCount }} 个步骤</template></span>
        </div>
        <div class="pr-actions"><span v-if="specification">{{ specification }}</span><span v-if="owner">产品负责人 {{ owner }}</span></div>
      </div>
      <nav aria-label="本批工艺路线">
        <button v-for="(s, i) in steps" type="button" :key="i" :aria-pressed="i === index" @click="index = i">
          <span>{{ s.displayNo === "—" ? i + 1 : s.displayNo }}</span>{{ s.name }}
        </button>
      </nav>
      <div class="br-detail">
        <div class="pr-actions">
          <strong>{{ step.name }}</strong>
          <small v-if="operations.length">{{ operations.length }} 个步骤</small>
          <small v-if="records.length">{{ records.length }} 个记录项</small>
          <small v-if="step.equipmentIds.length">{{ step.equipmentIds.length }} 台候选设备</small>
        </div>
        <p v-if="step.parameters">{{ step.parameters }}</p>
        <ol v-if="operations.length">
          <li v-for="o in operations" :key="o.code">
            <b>{{ o.name }}</b>
            <span v-if="o.note">{{ o.note }}</span>
            <span v-for="(m, i) in o.items" :key="i" class="br-item">
              {{ m.name }}{{ m.unit ? ' (' + m.unit + ')' : '' }}{{ m.required ? ' *' : '' }}{{ m.inputType === 'DURATION' ? ' · 自动' : '' }}
              <small v-if="processLabel(m)"> · {{ processLabel(m) }}</small>
            </span>
          </li>
        </ol>
        <p v-for="f in separate" :key="f.code"><b>{{ f.testPoints.length ? '请验 · ' : '' }}{{ f.name }}</b>　{{ f.metrics.map(m => m.name).join('、') }}</p>
        <small v-if="!operations.length && !step.forms.length">该历史版本仅配置了工序。</small>
      </div>
    </template>
  </section>
</template>
<style scoped>
.br-panel { min-width:0; display:grid; gap:12px; padding:15px; border:1px solid var(--line); background:var(--surface-muted); border-radius:10px; font-size:13px; color:var(--text-secondary); overflow-wrap:anywhere; }
.br-panel :is(h3,b,strong) { color:var(--ink); }
.br-head, .br-panel nav, .br-detail li { display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
.br-head { justify-content:space-between; }
.br-panel nav button { border:1px solid var(--line); border-radius:7px; padding:8px 12px; color:var(--ink); background:var(--surface); text-align:left; }
.br-panel nav button span { font-size:12px; margin-right:7px; font-variant-numeric:tabular-nums; }
.br-panel nav button:hover { border-color:var(--brand); }
.br-panel nav button[aria-pressed=true] { color:var(--brand-contrast); background:var(--brand); border-color:var(--brand); }
.br-detail { padding:13px 15px; background:var(--surface); border:1px solid var(--line); border-radius:8px; display:grid; min-width:0; gap:8px; }
.br-detail ol { margin:0; padding:0; display:grid; counter-reset:op; max-height:235px; overflow:auto; }
.br-detail li { counter-increment:op; border-top:1px solid var(--line); padding:8px 0; }
.br-detail li:last-child { padding-bottom:0; }
.br-detail li::before { content:counter(op,decimal-leading-zero); color:var(--brand); font-size:12px; }
.br-detail li b { min-width:8em; font-weight:500; }
.br-item { padding:2px 7px; font-size:12px; background:var(--surface-muted); border-radius:5px; }
</style>

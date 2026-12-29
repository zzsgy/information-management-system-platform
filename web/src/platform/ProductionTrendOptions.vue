<script setup lang="ts">
import { computed, ref } from "vue";
import { recipeTrendGroups, setTrendEnabled, setTrendMethod, type BatchValueMethod, type TemplateStep } from "./productionTemplates";

/** 在工序内集中核对各步骤的曲线，填报预览和已启用版本只能查看。 */
const props = defineProps<{ step: TemplateStep; preview: boolean }>();
const emit = defineEmits<{ snapshot: [] }>();
const expanded = ref(false);
const groups = computed(() => recipeTrendGroups(props.step));
const count = computed(() => groups.value.reduce((n, g) => n + g.enabled, 0));
const methods: Record<BatchValueMethod, string> = {
  LAST: "末次实测值", MAX: "最大值", MIN: "最小值", AVG: "平均值", OCCURRENCE: "指定第几次",
};
</script>

<template>
  <div v-if="groups.length" class="pe-trend">
    <button class="pe-trend-toggle" :aria-expanded="expanded" @click="expanded = !expanded">
      <svg width="18" height="18" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
        <path d="M2 2v15h16M5 12l4-5 4 3 5-7" stroke-linejoin="round" stroke-linecap="round" />
      </svg>
      <strong>{{ preview ? '大屏曲线' : '大屏曲线设置' }}</strong>
      <small>{{ groups.length }} 组 · 已参与 {{ count }} 项</small>
      <span>{{ expanded ? '收起 ⌃' : '展开 ⌄' }}</span>
    </button>
    <div v-if="expanded" class="pe-trend-body">
      <p class="pe-hint">同一工序按监测项目和单位分组，每组未勾选默认曲线时显示前 3 个参与项。关闭曲线不影响记录填写与预警。</p>
      <p v-if="!preview" class="pe-hint">若需多次检测，请在记录项设置「⋯」中将记录频次改为「不定时多次」。按序号取值时，未测到指定次数的批次留空。</p>
      <section v-for="(group, i) in groups" :key="i" class="pe-trend-group">
        <div class="pe-bar">
          <strong>{{ group.project || '未命名项目' }}{{ group.unit ? '（' + group.unit + '）' : '' }}</strong>
          <small>{{ group.enabled }} / {{ group.rows.length }} 项参与 · {{ group.selected ? '默认 ' + group.selected + ' 条' : '自动选择' }}</small>
        </div>
        <div v-for="({ metric: m, stepName, formName }, j) in group.rows" :key="j" class="pe-trend-row">
          <div class="pe-trend-title">
            <strong>{{ m.name || '未命名记录项' }}</strong>
            <small>{{ [stepName, formName].filter(Boolean).join(' · ') }}</small>
          </div>
          <div class="pe-trend-flags">
            <label class="pe-check">
              <input type="checkbox" :checked="m.trendEnabled !== false" :disabled="preview"
                @change="setTrendEnabled(m, ($event.target as HTMLInputElement).checked)" />参与大屏
            </label>
            <label class="pe-check">
              <input type="checkbox" v-model="m.trendDefault" :disabled="preview || m.trendEnabled === false || (!m.trendDefault && group.selected >= 20)" />
              默认展示
            </label>
          </div>
          <template v-if="m.trendEnabled !== false">
            <div class="pe-trend-method">
              <template v-if="m.mode === 'MULTI'">
                <select :value="m.trendMethod || 'LAST'" :disabled="preview" aria-label="批次取值方式"
                  @change="setTrendMethod(m, ($event.target as HTMLSelectElement).value as BatchValueMethod)">
                  <option v-for="(name, method) in methods" :key="method" :value="method">{{ name }}</option>
                </select>
                <label v-if="m.trendMethod === 'OCCURRENCE'">第
                  <input type="number" aria-label="检测序号" min="1" max="2147483647" step="1" :disabled="preview" :value="m.trendOccurrence" placeholder="序号"
                    @input="m.trendOccurrence = ($event.target as HTMLInputElement).valueAsNumber || undefined" />
                  次
                </label>
              </template>
              <small v-else>{{ m.inputType === 'DURATION' ? '自动计算时长' : '单次实测值' }}</small>
            </div>
            <div class="pe-trend-palette">
              <label :style="{ background: m.trendColor || undefined }" :title="m.trendColor || '自动配色，点击指定固定颜色'">
                <input type="color" aria-label="曲线颜色" :value="m.trendColor || '#17b99c'" :disabled="preview"
                  @input="m.trendColor = ($event.target as HTMLInputElement).value" />
              </label>
              <button v-if="m.trendColor && !preview" class="text-button" @click="emit('snapshot'); m.trendColor = null">恢复自动</button>
              <small v-else>{{ m.trendColor || '自动配色' }}</small>
            </div>
          </template>
          <small v-else class="pe-trend-off">不在趋势图中展示</small>
        </div>
      </section>
    </div>
  </div>
</template>

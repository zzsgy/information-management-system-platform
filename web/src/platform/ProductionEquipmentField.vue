<script setup lang="ts">
import { computed } from "vue";
import type { ProductionEquipment } from "./productionApi";

const props = defineProps<{
  items: ProductionEquipment[];
  workshop: string;
  nodeName: string;
  required?: boolean;
}>();
const equipment = defineModel<string>({ required: true });
/** 手工登记内容保持原样，只对候选设备按车间、工序和启用状态筛选。 */
const choices = computed(() => props.items.filter(item =>
  item.enabled && item.workshop === props.workshop && item.nodeName === props.nodeName.trim(),
));
</script>
<template>
  <div class="pr-device-field">
    <label>设备或罐号
      <input v-model="equipment" maxlength="100" :required="required" placeholder="填写现场编号，或点选下方设备" />
    </label>
    <div v-if="choices.length" class="pr-device-choices" role="group" :aria-label="workshop + ' ' + nodeName + ' 可选设备'">
      <button v-for="item in choices" :key="item.id" type="button" class="secondary"
        :title="item.name" @click="equipment = item.status === 'EXAMPLE' ? item.code + '（示例）' : item.code">
        {{ item.code }}{{ item.status === 'EXAMPLE' ? '（示例）' : '' }}
      </button>
    </div>
  </div>
</template>

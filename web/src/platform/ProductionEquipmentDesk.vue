<script setup lang="ts">
import { computed, nextTick, ref } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import EmptyState from "./EmptyState.vue";
import { nodeWorkshop, productionWriter, type ProductionEquipment, type ProductionRoute } from "./productionApi";

const props = defineProps<{ canEdit: boolean; items: ProductionEquipment[]; routes: ProductionRoute[]; loading: boolean; loadFailed: boolean }>();
const emit = defineEmits<{ reload: [] }>();
type EquipmentForm = Required<Omit<ProductionEquipment, "id" | "version">>;
const workshops = computed(() => [...new Set(props.routes.map(route => route.workshop))].sort());
const filterShop = ref(""), search = ref("");
const rows = computed(() => {
  const needle = search.value.trim().toLowerCase();
  return props.items.filter(row => (!filterShop.value || row.workshop === filterShop.value) &&
    [row.code, row.name, row.nodeName, ...(row.points || []).map(p => p.tag)].some(value => value.toLowerCase().includes(needle)));
});
const form = ref<EquipmentForm | null>(null), original = ref<ProductionEquipment | null>(null);
const codeInput = ref<HTMLInputElement>();
const busy = ref(false), error = ref(""), notice = ref("");
const write = productionWriter();
/** 工序可选用当前路线中的正式写法；公用设备等其他位置也支持手填。 */
const nodes = computed(() => [...new Set(props.routes.flatMap(route => route.nodes
  .filter(node => nodeWorkshop(node.location) === form.value?.workshop).map(node => node.name)))]);

async function edit(item: ProductionEquipment | null) {
  original.value = item;
  form.value = item ? {
    workshop: item.workshop, code: item.code, name: item.name, nodeName: item.nodeName,
    status: item.status, enabled: item.enabled, points: (item.points || []).map(p => ({ ...p })),
  } : { workshop: filterShop.value || "B33", code: "", name: "", nodeName: "", status: "CONFIRMED", enabled: true, points: [] };
  error.value = ""; notice.value = "";
  await nextTick();
  codeInput.value?.focus();
}
/** 使用打开编辑表单时的版本，避免覆盖其他管理员刚保存的名称或启停状态。 */
async function save() {
  if (!form.value) return;
  const data = { ...form.value, code: form.value.code.trim(), name: form.value.name.trim(), nodeName: form.value.nodeName.trim() };
  const item = original.value;
  busy.value = true; error.value = "";
  try {
    if (item) await write("/equipment/" + item.id, "PUT", { ...data, version: item.version });
    else await write("/equipment", "POST", data);
    if (filterShop.value) filterShop.value = data.workshop;
    search.value = "";
    form.value = null;
    notice.value = data.code + (item ? " 的配置已保存。" : " 已加入设备台账。");
    emit("reload");
  } catch (failure) {
    error.value = (failure as Error).message;
    emit("reload");
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <section class="pr-card pr-equipment" :aria-label="canEdit ? '设备配置' : '设备台账'">
    <header>
      <div><h2>设备台账</h2><p v-if="canEdit" class="muted">按设备实际所在的车间和使用工序登记编号。</p></div>
      <button v-if="canEdit" class="primary" type="button" :disabled="busy || !!form" @click="edit(null)">
        <Icon name="plus" :size="16" />新增设备
      </button>
    </header>
    <form v-if="form" class="pr-form pr-equipment-editor" @submit.prevent="save">
      <h3>{{ original ? '编辑设备 · ' + original.code : '新增设备' }}</h3>
      <fieldset class="pr-fieldset" :disabled="busy">
        <label>所属车间<select v-model="form.workshop" required>
          <option v-for="shop in workshops" :key="shop">{{ shop }}</option>
        </select></label>
        <label>设备编号<input ref="codeInput" v-model.trim="form.code" maxlength="64" required autocomplete="off" /></label>
        <label>设备名称<input v-model.trim="form.name" maxlength="80" required /></label>
        <label>适用工序<input v-model.trim="form.nodeName" list="equipment-config-nodes" maxlength="120"
          placeholder="选择工序，或填写现场名称" required /></label>
        <datalist id="equipment-config-nodes"><option v-for="node in nodes" :key="node" :value="node" /></datalist>
        <label>编号性质<select v-model="form.status">
          <option value="CONFIRMED">已确认</option><option value="EXAMPLE">示例</option>
        </select></label>
        <label>使用状态<select v-model="form.enabled">
          <option :value="true">启用</option><option :value="false">停用</option>
        </select></label>
        <div class="pr-span">
          <div class="pr-actions">
            <strong>中控位号</strong>
            <button type="button" class="secondary" @click="form.points.push({tag: '', confirmed: false})">添加位号</button>
            <small class="muted">每个位号单独核对，修改位号后需重新确认。</small>
          </div>
          <div v-for="(point, i) in form.points" :key="i" class="pr-entry-row">
            <label>位号 {{ i + 1 }}<input v-model.trim="point.tag" required maxlength="80" @input="point.confirmed = false" /></label>
            <label>核对状态<select v-model="point.confirmed">
              <option :value="false">待核对</option><option :value="true">已核对</option>
            </select></label>
            <button type="button" class="text-button" @click="form.points.splice(i, 1)">移除位号</button>
          </div>
        </div>
        <p class="pr-span muted">启用后，该车间和工序的批次、报警填报会显示此编号。既往登记保留原编号。</p>
        <div class="pr-span pr-actions">
          <button class="primary" type="submit">{{ busy ? '保存中…' : '保存设备' }}</button>
          <button class="secondary" type="button" @click="form = null">取消</button>
        </div>
      </fieldset>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    </form>
    <p v-if="notice" class="pr-success" role="status">{{ notice }}</p>
    <div class="pr-equipment-filters">
      <label>筛选车间<select v-model="filterShop"><option value="">全部车间</option>
        <option v-for="shop in workshops" :key="shop">{{ shop }}</option>
      </select></label>
      <label>查找设备<input v-model="search" type="search" placeholder="输入编号、名称、工序或位号" /></label>
      <button class="secondary" type="button" :disabled="loading || busy" @click="emit('reload')">刷新</button>
    </div>
    <p v-if="loading && !items.length" role="status">正在读取设备台账…</p>
    <div v-else-if="rows.length" class="table-scroll">
      <table aria-label="生产设备台账">
        <thead><tr><th scope="col">设备编号</th><th scope="col">设备名称</th><th scope="col">车间</th>
          <th scope="col">适用工序</th><th scope="col">编号性质</th><th scope="col">中控位号</th><th scope="col">使用状态</th><th v-if="canEdit" scope="col">操作</th></tr></thead>
        <tbody>
          <tr v-for="item in rows" :key="item.id">
            <th scope="row">{{ item.code }}</th><td>{{ item.name }}</td><td>{{ item.workshop }}</td>
            <td>{{ item.nodeName }}</td><td>{{ item.status === 'CONFIRMED' ? '已确认' : '示例' }}</td>
            <td>
              <span v-if="!item.points?.length" class="muted">未登记</span>
              <div v-for="p in item.points" :key="p.tag">{{ p.tag }} · {{ p.confirmed ? "已核对" : "待核对" }}</div>
            </td>
            <td><span :class="item.enabled ? 'pr-pill' : 'muted'">{{ item.enabled ? '启用' : '停用' }}</span></td>
            <td v-if="canEdit"><button type="button" class="text-button" :aria-label="'编辑 ' + item.code" :disabled="busy || !!form" @click="edit(item)">编辑</button></td>
          </tr>
        </tbody>
      </table>
    </div>
    <EmptyState v-else-if="!loadFailed" :title="items.length ? '没有匹配的设备' : '暂无设备'"
      :hint="items.length ? '可切换车间或修改搜索内容。' : canEdit ? '点击新增设备登记车间、编号和适用工序。' : '登记后可在此查阅。'" />
  </section>
</template>

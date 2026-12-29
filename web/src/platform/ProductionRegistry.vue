<script setup lang="ts">
import { computed, ref } from "vue";
import { ApiError } from "./api";
import ProductionBatchRoute from "./ProductionBatchRoute.vue";
import { productionWriter, type ProductionCatalog, type ProductionOverview } from "./productionApi";

/** 建批只选择已启用的产品版本，产品草稿在独立的工艺配置页维护。 */
const props = defineProps<{ data: ProductionOverview; catalog: ProductionCatalog }>();
const emit = defineEmits<{ saved: [batch: string]; reload: [] }>();
const loadedRoute = ref("");
const batchProduct = ref(""),
  batchNo = ref(""),
  quantity = ref(""),
  unit = ref(""),
  procedureNo = ref(""),
  procedureVersion = ref(""),
  recordNo = ref("");
const author = ref(""),
  approver = ref(""),
  reviewer = ref("");
const materials = ref([{ name: "", quantity: "", unit: "" }]);
const batchProducts = computed(() => props.data.canManage ? props.catalog.products :
  props.catalog.products.filter(p => props.data.createWorkshops?.includes(p.workshop)));
const selected = computed(() =>
  batchProducts.value.find((p) => p.id === batchProduct.value),
);
const open = ref(false),
  busy = ref(false),
  error = ref(""),
  message = ref("");
const write = productionWriter();
async function save() {
  busy.value = true;
  error.value = "";
  message.value = "";
  try {
    if (!selected.value || selected.value.routeCode !== loadedRoute.value) throw Error("请先选择产品并核对生产工艺。");
    const result = await write<{ id: string }>("/batches", "POST", {
      productId: selected.value.id,
      productVersion: selected.value.version,
      batchNo: batchNo.value,
      quantity: quantity.value,
      unit: unit.value,
      procedureNo: procedureNo.value,
      procedureVersion: procedureVersion.value,
      recordNo: recordNo.value,
      author: author.value,
      approver: approver.value,
      reviewer: reviewer.value,
      materials: materials.value,
    });
    message.value = "批次已建立。";
    open.value = false;
    batchProduct.value = loadedRoute.value = "";
    batchNo.value = "";
    materials.value = [{ name: "", quantity: "", unit: "" }];
    emit("saved", result.id);
  } catch (e) {
    error.value = (e as Error).message;
    if (e instanceof ApiError && e.status === 409) emit("reload");
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <section class="pr-card pr-form pr-registry">
    <header>
      <h2>批次管理</h2>
      <button v-if="data.canManage || data.createWorkshops?.length" class="primary" :disabled="busy" @click="open = !open">
        {{ open ? "收起" : "新建批次" }}
      </button>
    </header>
    <p v-if="message" role="status">{{ message }}</p>
    <form v-if="open" @submit.prevent="save">
      <fieldset class="pr-fieldset" :disabled="busy">
        <label>已登记产品<select v-model="batchProduct" required @change="error = ''">
            <option value="">选择产品</option>
            <option v-for="p in batchProducts" :key="p.id" :value="p.id">
              {{ p.name }} · {{ p.workshop }} · 工艺 V{{ p.version }}
            </option>
          </select></label>
        <label
          >生产批号<input required maxlength="120" v-model.trim="batchNo"
        /></label>
        <ProductionBatchRoute v-if="selected" :route="selected.routeCode" :version="selected.version"
          :owner="selected.owner" :specification="selected.specification" @loaded="loadedRoute = $event" />
        <p v-if="selected?.ownerAccess && selected.ownerAccess !== 'SUBMIT'" role="alert" class="pr-error">
          负责人 {{ selected.owner }} 当前无法办理生产指令或分配岗位，请先核对生产填报权限。建批不会自动授权。
        </p>
        <label
          >生产批量<input
            required
            type="number"
            min="0.00000001"
            step="any"
            v-model="quantity"
        /></label>
        <label
          >批量单位<input
            required
            v-model.trim="unit"
            placeholder="如 kg、L"
            maxlength="24"
        /></label>
        <label
          >执行工艺规程编号<input
            required
            v-model.trim="procedureNo" /></label
        ><label
          >规程版本号<input required v-model.trim="procedureVersion"
        /></label>
        <label
          >执行批生产记录编号<input required v-model.trim="recordNo"
        /></label>
        <label>制定人<input required v-model.trim="author" /></label
        ><label>批准人<input required v-model.trim="approver" /></label
        ><label>QA 审核人<input required v-model.trim="reviewer" /></label>
        <div class="pr-span">
          <h3>本批申领物料</h3>
          <div v-for="(m, i) in materials" :key="i" class="pr-entry-row">
            <label>物料名称<input required v-model.trim="m.name" /></label>
            <label
              >计划数量<input
                required
                type="number"
                min="0.00000001"
                step="any"
                v-model="m.quantity"
            /></label>
            <label>单位<input required v-model.trim="m.unit" /></label>
            <button
              type="button"
              class="text-button"
              :disabled="materials.length === 1"
              @click="materials.splice(i, 1)"
            >
              移除
            </button>
          </div>
          <button
            type="button"
            class="secondary"
            @click="materials.push({ name: '', quantity: '', unit: '' })"
          >
            添加物料
          </button>
        </div>
        <p v-if="error" class="pr-error pr-span" role="alert">{{ error }}</p>
        <div class="pr-actions pr-span">
          <button class="primary" type="submit" :disabled="!selected || selected.routeCode !== loadedRoute">{{ busy ? "保存中…" : "建立批次" }}</button>
          <small v-if="selected">本批将使用工艺 V{{ selected.version }}，后续产品改版不影响本批。</small>
        </div>
      </fieldset>
    </form>
  </section>
</template>

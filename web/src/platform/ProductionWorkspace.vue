<script setup lang="ts">
import { computed, onMounted, ref, watch, onBeforeUnmount } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import EmptyState from "./EmptyState.vue";
import { api, dateTime, profile } from "./api";
import { systemAdministrator as readOnly } from "./roleAccess";
import ProductionFollow from "./ProductionFollow.vue";
import ProductionRegistry from "./ProductionRegistry.vue";
import ProductionProductRegistry from "./ProductionProductRegistry.vue";
import ProductionRecordBook from "./ProductionRecordBook.vue";
import ProductionJobDesk from "./ProductionJobDesk.vue";
import ProductionBatchForm from "./ProductionBatchForm.vue";
import ProductionAlarmDesk from "./ProductionAlarmDesk.vue";
import ProductionEquipmentDesk from "./ProductionEquipmentDesk.vue";
import {
  getProductionEquipment,
  getEquipmentAlarms,
  getProductionOverview,
  getProductionDetail,
  materialStage,
  type ProductionCatalog,
  type ProductionDetail,
  type ProductionEquipment,
  type ProductionOverview,
} from "./productionApi";

/** 同一模块复用批次与路线信息；管理操作由专用页面展示。 */
const props = defineProps<{ mode: "employee" | "admin" }>();
const admin = computed(() => props.mode === "admin");
// 工作台按完整 hash 重新挂载页面，页签可收藏并用浏览器后退。
const equipmentView = admin.value && new URLSearchParams(location.hash.split("?")[1]).get("view") === "equipment";
const equipmentItems = ref<ProductionEquipment[]>([]);
const equipmentLoading = ref(false), equipmentError = ref("");
const overview = ref<ProductionOverview | null>(null),
  detail = ref<ProductionDetail | null>(null);
const error = ref(""),
  detailError = ref(""),
  loading = ref(true),
  detailLoading = ref(false);
const workshop = ref(""),
  keywords = ref(""),
  selectedId = ref(""),
  formBusy = ref(false);
const refreshDetail = ref(0);
let backgroundDetail=false;
const workshops = computed(() => [
  ...new Set(overview.value?.routes.map((r) => r.workshop) || []),
]);
const scope=ref("all");
const batches = computed(() => {
  const search = keywords.value.trim().toLocaleLowerCase();
  return (
    overview.value?.batches.filter(
      (r) =>
        (!workshop.value || workshop.value === r.workshop) &&
        (scope.value==="all" || (scope.value==="mine"?r.myDuty:r.leadId===profile.value?.user.id && !!r.openIssues?.length)) &&
        [r.batchNo, r.productName].some((text) =>
          text.toLocaleLowerCase().includes(search),
        ),
    ) || []
  );
});
const route = computed(() =>
  [...(overview.value?.versions||[]),...(overview.value?.routes||[])].find((r) => r.code === (detail.value?.executionRoute||detail.value?.routeCode)),
);
const params=new URLSearchParams(location.hash.split("?")[1]);
const followId=params.get("follow");
const productsView=params.get("view")==="products";
const editor = ref<InstanceType<typeof ProductionProductRegistry>>();
const recordBook = ref<InstanceType<typeof ProductionRecordBook>>();
defineExpose({ canLeave: () => editor.value?.canLeave() ?? recordBook.value?.canLeave() ?? true });
const jobsView=!admin.value || params.get("view")==="jobs";
const alarmDesk = computed(() => !equipmentView && !productsView && (readOnly.value || (admin.value && !jobsView && overview.value?.canManage)));
const onlineLegacy = computed(() => detail.value?.entryMode === "LEGACY" && detail.value.dataOrigin === "ONLINE");
const structured = computed(() => detail.value?.entryMode === "STRUCTURED" && detail.value.dataOrigin === "ONLINE");
const correctionOnly = computed(() => !overview.value?.canSubmit && !!profile.value?.actions.includes("PLATFORM.PRODUCTION_CORRECT"));
const catalog=ref<ProductionCatalog>({products:[],people:[]});
const catalogError=ref("");
async function loadCatalog(){
  try{catalog.value=await api<ProductionCatalog>("/production/catalog");catalogError.value=""}
  catch(e){catalogError.value=(e as Error).message}
}
async function registrySaved(id?:string){await loadCatalog();await load(id)}
let poll:ReturnType<typeof setInterval>|undefined;
let overviewRequest: AbortController | undefined;
let equipmentRequest: AbortController | undefined;

/** 设备目录独立刷新，即使目录读取失败也可以手工登记批次现场编号。 */
async function loadEquipment() {
  equipmentRequest?.abort();
  const controller = new AbortController();
  equipmentRequest = controller;
  equipmentLoading.value = true;
  equipmentError.value = "";
  try {
    const { items } = await getProductionEquipment(controller.signal);
    if (!controller.signal.aborted) equipmentItems.value = items;
  } catch (failure) {
    if (!controller.signal.aborted) equipmentError.value = (failure as Error).message;
  } finally {
    if (!controller.signal.aborted) equipmentLoading.value = false;
  }
}

/** 筛选后仅保留可见批次的选择；若原选项消失则选第一批。 */
watch(
  batches,
  (list) => {
    if (productsView || equipmentView) return;
    if (!list.some((b) => b.id === selectedId.value))
      selectedId.value = list[0]?.id || "";
  },
  { flush: "sync" },
);
/** 服务端的进度与资料读取可分别重试；快速切换时取消旧详情请求。 */
watch([selectedId, refreshDetail], async ([id], _, onCleanup) => {
  detailError.value = "";
  if (detail.value?.id !== id) detail.value = null;
  if(id!==detail.value?.id)backgroundDetail=false;
  if (!id) {
    detailLoading.value = false;
    return;
  }
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  detailLoading.value = true;
  try {
    const value = await getProductionDetail(id, controller.signal,!backgroundDetail);
    if (alarmDesk.value)
      value.alarms = (await getEquipmentAlarms(controller.signal,!backgroundDetail,id)).items;
    if (!controller.signal.aborted) detail.value = value;
  } catch (failure) {
    if (!controller.signal.aborted) {
      detail.value = null;
      detailError.value = (failure as Error).message;
    }
  } finally {
    if (!controller.signal.aborted) detailLoading.value = false;
  }
});
/** 刷新后保持当前筛选。新建成功时定位新批次，并在记录变更后重读详情。 */
async function load(pickId?: string, activity=true) {
  overviewRequest?.abort();
  const request = new AbortController();
  overviewRequest = request;
  loading.value = true;
  error.value = "";
  try {
    const data = await getProductionOverview(request.signal, activity);
    if (request.signal.aborted) return;
    if (!productsView && !equipmentView && (readOnly.value || (admin.value && !jobsView && data.canManage))) {
      data.alarms = (await getEquipmentAlarms(request.signal,activity)).items;
      if(request.signal.aborted)return;
    }
    const oldId = selectedId.value;
    if (pickId) {
      scope.value="all";
      keywords.value = "";
      workshop.value = "";
    }
    overview.value = data;
    if (pickId) selectedId.value = pickId;
    if (oldId && oldId === selectedId.value){backgroundDetail=!activity;refreshDetail.value++}

  } catch (failure) {
    if (!request.signal.aborted) {
      if(alarmDesk.value){overview.value=null; detail.value=null;}
      error.value = (failure as Error).message;
    }
  } finally {
    if (!request.signal.aborted) loading.value = false;
  }
}
/** 报警列表点选批号时回到该批次详情，包括之前在筛选条件外的批号。 */
function focusBatch(id: string) {
  scope.value="all";
  keywords.value = "";
  workshop.value = "";
  selectedId.value = id;
  document
    .getElementById("production-batch-area")
    ?.scrollIntoView({ block: "start" });
}
onMounted(() => {
  if(followId)return;
  // 配置和登记页不预取批次详情，也不轮询办理进度。
  void load(productsView || equipmentView ? undefined : params.get("batch") || undefined).then(() => {
    if (!equipmentView && ((readOnly.value || overview.value?.canEditProducts) && productsView || overview.value?.canSubmit || overview.value?.createWorkshops?.length || overview.value?.canManage || overview.value?.canRegister))
      void loadCatalog();
  });
  void loadEquipment();
  if (productsView || equipmentView) return;
  poll=setInterval(()=>{if(!document.hidden && !formBusy.value && !document.activeElement?.matches("input,textarea,select"))void load(undefined,false)},15000);
});
onBeforeUnmount(() => {
  clearInterval(poll);
  overviewRequest?.abort();
  equipmentRequest?.abort();
});
</script>
<template>
  <div class="production-work" v-if="followId"><ProductionFollow :id="followId" /></div>
  <div v-else class="production-work">
    <div v-if="!productsView" class="page-heading">
      <div>
        <h1>生产中心</h1>
        <p v-if="readOnly">平台 IT 仅可查看{{ equipmentView ? "设备和中控位号" : "批次进度、工序记录和检验结果" }}。</p>
        <p v-else>{{ equipmentView ? "维护生产设备和关联工序。" :
          admin ? "建立生产批次，跟踪生产进度。" : "选择生产批号，查看当前进度并提交节点单据。" }}</p>
      </div>
      <a v-if="overview" class="secondary" href="#/production/dashboard"><Icon name="chart" :size="16" />经营大屏</a>
    </div>
    <div v-if="error" class="pr-error" role="alert">
      {{ error }}
      <button type="button" class="text-button" @click="load()">
        重新加载
      </button>
    </div>
    <div v-if="!overview && loading" class="pr-card" role="status">
      正在读取{{ productsView ? "产品工艺" : "生产批次" }}…
    </div>
    <template v-if="overview">
      <div v-if="admin && !readOnly && !(equipmentView ? overview.canManageEquipment : overview.canManage || (!productsView && overview.createWorkshops?.length))" class="pr-card" role="alert">
        {{ !equipmentView && !productsView && profile?.actions.includes("PLATFORM.PRODUCTION_CREATE")
          ? "尚未授权建批车间，请在人员授权中设置中控建批范围。" : "当前账号没有生产管理权限。" }}
      </div>
      <template v-else>
        <div class="pr-error" role="alert" v-if="catalogError">{{catalogError}} <button @click="loadCatalog">重新读取产品及人员</button></div>
        <div v-if="equipmentError" class="pr-error" role="alert">
          设备目录读取失败。{{ equipmentError }}
          <button type="button" class="text-button" @click="loadEquipment">重新加载</button>
        </div>
        <ProductionEquipmentDesk v-if="equipmentView" :can-edit="overview.canManageEquipment" :items="equipmentItems" :routes="overview.routes"
          :loading="equipmentLoading" :load-failed="!!equipmentError" @reload="loadEquipment" />
        <template v-else>
        <ProductionProductRegistry v-if="productsView" ref="editor" :data="overview" :catalog="catalog" :equipment="equipmentItems" :read-only="readOnly" @saved="registrySaved"/>
        <ProductionRegistry v-else-if="admin && !jobsView" :data="overview" :catalog="catalog" @saved="registrySaved" @reload="loadCatalog"/>
        <div v-if="!productsView" class="pr-body" id="production-batch-area">
          <section class="pr-card pr-picker">
            <header>
              <h2>批次台账</h2>
              <button
                type="button"
                class="text-button"
                :disabled="loading || formBusy"
                @click="load()"
              >
                刷新
              </button>
            </header>
            <div class="pr-filter"><label v-if="!readOnly">办理范围<select v-model="scope" :disabled="formBusy"><option value="all">全部批次</option><option value="mine">我负责的批次</option><option value="issues">我的异常待办</option></select></label>
              <label
                >生产车间<select v-model="workshop" :disabled="formBusy">
                  <option value="">全部车间</option>
                  <option v-for="w in workshops" :key="w">{{ w }}</option>
                </select></label
              >
              <label
                >产品或批号<input
                  type="search"
                  v-model="keywords"
                  :disabled="formBusy"
                  placeholder="输入名称或生产批号"
              /></label>
            </div>
            <div class="pr-list" v-if="batches.length">
              <button
                v-for="item in batches"
                :key="item.id"
                type="button"
                class="pr-option"
                :aria-pressed="selectedId === item.id"
                :disabled="formBusy"
                @click="selectedId = item.id"
              >
                <strong>{{ item.productName }}</strong
                ><span class="pr-no">{{ item.batchNo }}</span
                ><small>{{ item.workshop }} · {{ item.nodeName }}<template v-if="item.currentOwner"> · {{item.currentOwner}}</template></small><small>{{dateTime(item.updatedAt)}}</small><small v-if="materialStage(item)">{{materialStage(item)}}</small><small v-if="item.openIssues?.length" class="pr-warn">异常待办 {{item.openIssues.length}} 项</small>
              </button>
            </div>
            <EmptyState
              v-else
              :title="
                overview.batches.length ? '没有匹配的批次' : '暂无生产批次'
              "
              :hint="
                overview.batches.length
                  ? '可切换车间或修改搜索内容。'
                  : admin
                    ? '点击新建批次，从生产指令开始登记。'
                    : '管理员建立批次后可在这里查看。'
              "
            />
          </section>
          <div class="pr-selection">
            <div v-if="detailError" class="pr-error" role="alert">
              {{ detailError }}
              <button
                type="button"
                class="text-button"
                @click="refreshDetail++"
              >
                重试
              </button>
            </div>
            <ProductionRecordBook v-if="structured && detail && detail.pickingState === 'CHECKED' && (readOnly || overview.canSubmit || correctionOnly)" ref="recordBook"
              :key="'book'+detail.id" :batch="detail" :correction-only="correctionOnly" @saved="load()" @busy="formBusy=$event" />
            <ProductionJobDesk v-if="detail?.productId && route && (onlineLegacy || (structured && (overview.canSubmit || readOnly)))" :key="'job'+detail.id" :batch="detail" :route="route" :catalog="catalog" :can-submit="overview.canSubmit" @saved="load()" @busy="formBusy=$event"/>
            <p class="muted" v-if="!readOnly && structured && detail?.pickingState !== 'CHECKED'">领料核对签字后，按工序顺序填写生产记录。</p>
            <p class="muted" v-else-if="!readOnly && detail && !onlineLegacy && !(structured && (overview.canSubmit || correctionOnly))">此批次在当前页面只读。</p>
            <ProductionBatchForm
              v-if="detail && route"
              :key="detail.id"
              :batch="detail"
              :route="route"
              :admin="admin && overview.canManage && onlineLegacy"
              :can-submit="overview.canSubmit && onlineLegacy"
              :equipment-items="equipmentItems"
              @busy="formBusy = $event"
              @saved="load()"
            />
            <div v-else-if="detailLoading" class="pr-card" role="status">
              正在读取批次详情…
            </div>
            <div v-else-if="!detailError" class="pr-card">
              <EmptyState
                title="请选择生产批次"
                hint="选择批号后，可在这里查看工序、设备及节点资料。"
                icon="folder"
              />
            </div>
          </div>
        </div>
        <ProductionAlarmDesk
          v-if="alarmDesk"
          :data="overview"
          :equipment-items="equipmentItems"
          @saved="load()"
          @batch="focusBatch"
        />
        </template>
      </template>
    </template>
  </div>
</template>
<style src="./productionWorkspace.css"></style>

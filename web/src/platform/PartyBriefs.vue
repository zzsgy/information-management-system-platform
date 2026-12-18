<script setup lang="ts">
import { computed, reactive, ref } from "vue";
import { can, dateTime } from "./api";
import { saveOffice, type OfficeListRef } from "./office";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import Icon from "../preview/PlatformIcon.vue";

/** 草稿和已撤回简报仅由本项管理人员维护。 */
const states = { DRAFT: "草稿", PUBLISHED: "已发布", WITHDRAWN: "已撤回" };
interface Brief {
  id: string;
  title: string;
  content: string;
  editor: string;
  state: keyof typeof states;
  updatedAt: string;
  version: number;
}
const manager = computed(() => can("PLATFORM.PARTY_BRIEF_MANAGE"));
const list = ref<OfficeListRef>(),
  target = ref<Brief>();
const titles = {
  edit: "保存草稿",
  publish: "发布简报",
  withdraw: "撤回简报",
  view: "阅读简报",
};
const mode = ref<keyof typeof titles>(),
  draft = reactive({ title: "", content: "" });
let id = "";
/** 发布和撤回前展示原文。编辑复制到独立草稿，取消时不会改变原列表。 */
function open(action: keyof typeof titles, row?: Brief) {
  mode.value = action;
  target.value = row;
  id = row?.id ?? crypto.randomUUID();
  draft.title = row?.title ?? "";
  draft.content = row?.content ?? "";
}
async function save() {
  const path = "/office/briefs/" + id;
  return mode.value === "edit"
    ? saveOffice(path, { ...draft, version: target.value?.version })
    : saveOffice(path + "/" + mode.value, { version: target.value?.version });
}
function saved() {
  if (!target.value) list.value?.reset();
  else void list.value?.refresh();
  mode.value = undefined;
}
</script>

<template>
  <!-- @vue-generic {Brief} -->
  <OfficeList
    ref="list"
    section="党建工作"
    heading="党建简报"
    icon="file"
    :filters="manager ? states : undefined"
    path="/office/briefs"
    :description="
      manager
        ? '撰写简报、核对原文并发布。需要修订时请先撤回。'
        : '查阅已发布的党建工作动态和学习简报。'
    "
    placeholder="搜索标题或正文"
    empty="暂无党建简报"
  >
    <template #actions
      ><button v-if="manager" class="primary" @click="open('edit')">
        <Icon name="plus" :size="16" />撰写简报
      </button></template
    >
    <template #default="{ row }">
      <div class="office-main">
        <div class="office-heading">
          <strong>{{ row.title }}</strong
          ><span
            v-if="manager"
            class="office-tag"
            :class="{ quiet: row.state !== 'PUBLISHED' }"
            >{{ states[row.state] }}</span
          >
        </div>
        <span class="office-meta"
          >{{ row.editor }}　{{ dateTime(row.updatedAt) }}</span
        >
        <span class="brief-excerpt">{{ row.content }}</span>
      </div>
      <div class="office-actions">
        <button class="secondary" @click="open('view', row)">阅读全文</button>
        <template v-if="manager">
          <button
            v-if="row.state === 'PUBLISHED'"
            class="text-button"
            @click="open('withdraw', row)"
          >
            撤回
          </button>
          <template v-else
            ><button class="secondary" @click="open('edit', row)">编辑</button>
            <button class="primary" @click="open('publish', row)">
              发布
            </button></template
          >
        </template>
      </div>
    </template>
  </OfficeList>
  <OfficeDialog
    v-if="mode"
    :title="mode === 'edit' ? (target ? '编辑简报' : '撰写简报') : titles[mode]"
    :action="titles[mode]"
    :save="mode === 'view' ? undefined : save"
    @close="mode = undefined"
    @saved="saved"
  >
    <template v-if="mode === 'edit'">
      <label
        >简报标题<input v-model.trim="draft.title" maxlength="120" required
      /></label>
      <label
        >正文<textarea
          v-model.trim="draft.content"
          rows="13"
          maxlength="20000"
          required
        />
      </label>
    </template>
    <template v-else>
      <p v-if="mode === 'publish'" class="office-note">
        确认发布后，具有党建简报权限的人员可以阅读。
      </p>
      <p v-if="mode === 'withdraw'" class="office-note">
        撤回后仅管理人员可见，仍可修改并重新发布。
      </p>
      <h3>{{ draft.title }}</h3>
      <p class="office-text">{{ draft.content }}</p>
    </template>
  </OfficeDialog>
</template>
<style scoped>
.brief-excerpt {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  line-height: 1.7;
  overflow: hidden;
}
</style>

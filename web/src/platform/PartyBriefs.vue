<script setup lang="ts">
import { computed, reactive, ref } from "vue";
import { can, dateTime } from "./api";
import { partyFile, saveOffice, type OfficeListRef } from "./office";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import Icon from "../preview/PlatformIcon.vue";

/** 草稿和已撤回简报仅由本项管理人员维护。 */
const states = { DRAFT: "草稿", PUBLISHED: "已发布", WITHDRAWN: "已撤回" };
const kinds = {
  SUPERIOR: "上级发文",
  BRANCH: "支部发文",
  NOTICE: "公示文件",
  BRIEF: "简报",
};
interface Brief {
  kind: keyof typeof kinds;
  pages: number;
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
  publish: "发布文件",
  withdraw: "撤回文件",
  view: "阅读文件",
};
const mode = ref<keyof typeof titles>(),
  draft = reactive({ title: "", content: "", kind: "BRIEF" as Brief["kind"] });
const upload = ref<File>(),
  removeFile = ref(false);
let id = "";
/** 发布和撤回前展示原文。编辑复制到独立草稿，取消时不会改变原列表。 */
function open(action: keyof typeof titles, row?: Brief) {
  mode.value = action;
  target.value = row;
  id = row?.id ?? crypto.randomUUID();
  draft.kind = row?.kind ?? "BRIEF";
  upload.value = undefined;
  removeFile.value = false;
  draft.title = row?.title ?? "";
  draft.content = row?.content ?? "";
}
async function save() {
  const path = "/office/briefs/" + id;
  const file = upload.value
    ? await partyFile(
        upload.value,
        upload.value.name.toLowerCase().endsWith(".pdf") ? 8 : 2,
      )
    : removeFile.value
      ? null
      : undefined;
  return mode.value === "edit"
    ? saveOffice(path, { ...draft, file, version: target.value?.version })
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
    heading="党务公开"
    icon="file"
    :categories="kinds"
    :filters="manager ? states : undefined"
    path="/office/briefs"
    :description="
      manager
        ? '管理发文、公示和简报。已发布的内容需先撤回再修订。'
        : '查阅上级和支部发文、公示文件及简报。'
    "
    placeholder="搜索标题或正文"
    empty="暂无党务公开内容"
  >
    <template #actions
      ><button v-if="manager" class="primary" @click="open('edit')">
        <Icon name="plus" :size="16" />新增文件
      </button></template
    >
    <template #default="{ row }">
      <div class="office-main">
        <div class="office-heading">
          <span class="office-tag">{{ kinds[row.kind] }}</span
          ><strong>{{ row.title }}</strong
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
    :title="mode === 'edit' ? (target ? '编辑文件' : '新增文件') : titles[mode]"
    :action="titles[mode]"
    :save="mode === 'view' ? undefined : save"
    @close="mode = undefined"
    @saved="saved"
  >
    <template v-if="mode === 'edit'">
      <label
        >文件类别<select v-model="draft.kind">
          <option v-for="(name, key) in kinds" :key="key" :value="key">
            {{ name }}
          </option>
        </select></label
      >
      <label
        >文件标题<input v-model.trim="draft.title" maxlength="120" required
      /></label>
      <label
        >正文<textarea
          v-model.trim="draft.content"
          rows="13"
          maxlength="20000"
          required
        />
      </label>
      <label
        >附件（可选）<input
          type="file"
          accept=".pdf,.jpg,.jpeg,.png"
          @change="upload = ($event.target as HTMLInputElement).files?.[0]"
        />
        <small
          >PDF 最多 20 页、8 MB，PNG 或 JPEG 不超过 2
          MB。上传后按页阅读。</small
        ></label
      >
      <label v-if="target?.pages && !upload" class="checkbox-label"
        ><input type="checkbox" v-model="removeFile" />移除原附件（{{
          target.pages
        }}
        页）</label
      >
    </template>
    <template v-else>
      <p v-if="mode === 'publish'" class="office-note">
        确认发布后，具有党务公开权限的人员可以阅读。
      </p>
      <p v-if="mode === 'withdraw'" class="office-note">
        撤回后仅管理人员可见，仍可修改并重新发布。
      </p>
      <h3>{{ draft.title }}</h3>
      <p class="office-text">{{ draft.content }}</p>
      <template v-if="target?.pages">
        <a
          v-for="page in target.pages"
          :key="page"
          :href="'/api/v1/office/briefs/' + target.id + '/pages/' + page"
          target="_blank"
          rel="noopener"
        >
          <img
            :src="'/api/v1/office/briefs/' + target.id + '/pages/' + page"
            loading="lazy"
            :alt="'查看附件第 ' + page + ' 页原图'"
            style="width: 100%; border: 1px solid var(--line)"
          />
        </a>
      </template>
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

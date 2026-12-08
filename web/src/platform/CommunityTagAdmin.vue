<script setup lang="ts">
import { inject, ref } from 'vue';
import { mutate } from './api';
import { channels, type CommunityTag } from './community';
import { useCommunityTags } from './communityTags';

/** 合并提交期间锁定上级页签，防止另一个管理操作覆盖提示。 */
const emit = defineEmits<{ busy: [value: boolean] }>();
const channel = ref<string>(channels[0].code);
const { search, page, items, loading, maxPage, total, error, reload } = useCommunityTags(() => channel.value, 12, true);
/** 待合并词与保留词可从同一分类的不同页选择。 */
const source = ref<CommunityTag>(), target = ref<CommunityTag>();
const saving = ref(false), feedback = ref(''), saveError = ref('');
const askPassword = inject<(prompt: string) => Promise<string | null>>('askPassword')!;
/** 切换分类或人工刷新时撤销未确认的选择，防止跨分类提交。 */
function reset() { source.value = undefined; target.value = undefined; feedback.value = ''; saveError.value = ''; }
/** 接口使用源标签的版本和再验证凭证，成功后重新加载分类词库。 */
async function merge() {
  const from = source.value, into = target.value;
  if (!from || !into || from.id === into.id || saving.value) return;
  saving.value = true; emit('busy', true); saveError.value = ''; feedback.value = '';
  try {
    const password = await askPassword('将「' + from.name + '」合并到「' + into.name + '」，关联帖子统一使用「' + into.name + '」');
    if (password === null) return;
    await mutate('/admin/community/tags/' + from.id + '/merge', 'POST', { targetId: into.id }, from.id,
      'COMMUNITY_TAG', 'MERGE_COMMUNITY_TAG', password, from.rowVersion);
    reset(); feedback.value = '已将「' + from.name + '」合并到「' + into.name + '」。'; reload();
  } catch (e) { saveError.value = (e as Error).message; }
  finally { saving.value = false; emit('busy', false); }
}
</script>

<template>
  <section class="review-panel tag-admin" aria-label="分类标签管理">
    <div class="tag-admin-head">
      <label>分类<select v-model="channel" :disabled="saving" @change="reset(); search = ''; page = 1">
        <option v-for="item in channels" :key="item.code" :value="item.code">{{ item.name }}</option>
      </select></label>
      <input v-model="search" type="search" maxlength="24" placeholder="搜索分类内的标签" aria-label="搜索管理标签" :disabled="saving" />
      <button type="button" class="secondary" :disabled="loading || saving" @click="reset(); reload()">刷新</button>
    </div>
    <div v-if="source" class="merge-panel">
      <div><strong>待合并标签</strong><span># {{ source.name }}</span></div>
      <div><strong>保留标签</strong><span>{{ target ? '# ' + target.name : '请从下方选择' }}</span></div>
      <div class="merge-actions"><button type="button" class="secondary" :disabled="saving" @click="reset">取消</button>
        <button type="button" class="primary" :disabled="!target || saving" @click="merge">确认合并</button></div>
    </div>
    <p v-if="feedback" role="status" class="tag-notice">{{ feedback }}</p>
    <p v-if="saveError || error" role="alert" class="form-error">{{ saveError || error }}</p>
    <p v-if="loading" role="status" class="muted">正在读取标签…</p>
    <p v-else-if="!items.length && !error" class="muted">{{ search ? '没有找到匹配的标签。' : '此分类暂无标签。' }}</p>
    <ul v-else-if="items.length" class="tag-admin-list">
      <li v-for="item in items" :key="item.id">
        <strong># {{ item.name }}</strong><small>{{ item.count }} 篇动态</small>
        <button v-if="!source" type="button" class="secondary" :disabled="saving" @click="source = item; feedback = ''; saveError = ''">合并到…</button>
        <span v-else-if="source.id === item.id" class="tag-role">待合并</span>
        <span v-else-if="target?.id === item.id" class="tag-role">已选保留</span>
        <button v-else type="button" class="secondary" :disabled="saving" @click="target = item">选为保留标签</button>
      </li>
    </ul>
    <div v-if="maxPage > 1" class="tag-admin-pager"><small>共 {{ total }} 项 · {{ page }} / {{ maxPage }}</small>
      <button type="button" class="secondary" :disabled="saving || page <= 1" @click="page--">上一页</button>
      <button type="button" class="secondary" :disabled="saving || page >= maxPage" @click="page++">下一页</button>
    </div>
  </section>
</template>

<style scoped>
.tag-admin { display: grid; gap: 16px; color: var(--ink); }
.tag-admin-head, .tag-admin-head label, .tag-admin-pager, .merge-actions {
  display: flex; flex-wrap: wrap; align-items: center; gap: 8px;
}
.tag-admin-head label { font-size: 14px; font-weight: 600; }
.tag-admin-head input { width: min(100%, 210px); }
.tag-admin-head select { width: auto; max-width: 100%; }
.tag-admin-list { list-style: none; margin: 0; padding: 0; }
.tag-admin-list li { display: grid; grid-template-columns: minmax(0, 1fr) auto minmax(86px, auto); align-items: center; gap: 10px; padding: 10px 0; border-top: 1px solid var(--line); }
.tag-admin-list strong, .merge-panel span { overflow-wrap: anywhere; }
.tag-admin-list small, .tag-admin-pager small { color: var(--text-secondary); }
.tag-role { justify-self: center; color: var(--brand); font-size: 13px; }
.merge-panel { display: flex; flex-wrap: wrap; align-items: center; gap: 12px 24px; padding: 14px; border-radius: var(--radius-control); background: var(--brand-soft); }
.merge-panel > div:not(.merge-actions) { display: grid; gap: 4px; min-width: 0; }
.merge-panel strong { color: var(--text-secondary); font-size: 12px; }
.merge-actions { margin-inline-start: auto; }
.tag-notice { color: var(--success); }
.tag-admin-pager { justify-content: flex-end; }
</style>

import { computed, ref, watch } from 'vue';
import { api, query } from './api';
import type { CommunityTag, ForumPage } from './community';

/** 按分类读取标签。普通入口仅列公开帖子所用标签；管理入口由服务端校验社区管理权限。 */
export function useCommunityTags(channel: () => string, pageSize: number, admin = false) {
  /** 搜索和页号只在当前页面保存；切换搜索条件时回到第一页。 */
  const search = ref(''), page = ref(1), revision = ref(0);
  const items = ref<CommunityTag[]>([]), total = ref(0), error = ref(''), loading = ref(false);
  const maxPage = computed(() => Math.max(1, Math.ceil(total.value / pageSize)));
  watch([channel, search], () => { page.value = 1; }, { flush: 'sync' });

  watch([channel, search, page, revision], ([code, input, currentPage], previous, onCleanup) => {
    /** 请求只可回填仍在浏览的分类、关键词及页码。 */
    let active = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    onCleanup(() => { active = false; clearTimeout(timer); });
    items.value = []; total.value = 0; error.value = ''; loading.value = Boolean(code);
    if (!code) return;
    async function load() {
      try {
        const path = admin ? '/admin/community/tags' : '/community/tags';
        const params = query({ channel: code, q: input.trim(), page: currentPage, pageSize });
        const result = await api<ForumPage<CommunityTag>>(path + '?' + params);
        if (!active) return;
        total.value = result.total;
        if (currentPage > maxPage.value) { page.value = maxPage.value; return; }
        items.value = result.items;
      } catch (e) { if (active) error.value = (e as Error).message; }
      finally { if (active) loading.value = false; }
    }
    if (input && previous?.[1] !== input) timer = setTimeout(load, 180);
    else void load();
  }, { immediate: true });
  return { search, page, items, total, maxPage, error, loading, reload: () => { revision.value++; } };
}

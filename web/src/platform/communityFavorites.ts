import { ref, watch } from 'vue';
import { api, profile } from './api';

/** 发帖区与各评论区共用当前账号的收藏快照，只在浏览器会话内暂存。 */
export const emojiFavorites = ref<string[]>([]);
export const favoriteImages = ref<{ id: string }[]>([]);
export const favoritesReady = ref(false), favoritesLoading = ref(false), favoritesSaving = ref(false);
export const favoritesError = ref('');
export const favoritePath = '/community/emoji-favorites';
/** 阻止慢请求覆盖后续写入或切换账号后的状态。 */
let generation = 0;
watch(() => profile.value?.user.id, () => {
  ++generation;
  emojiFavorites.value = []; favoriteImages.value = []; favoritesReady.value = false;
  favoritesLoading.value = false; favoritesSaving.value = false; favoritesError.value = '';
}, { flush: 'sync' });

/** 图片仅通过当前账号会话读取，内容没有持久化到浏览器。 */
export function favoriteImageSource(id: string) {
  return '/api/v1' + favoritePath + '/images/' + encodeURIComponent(id);
}

/** 快照请求按代次发布，保证较早的读取不会覆盖后一条管理动作。 */
async function refresh(current: number) {
  favoritesLoading.value = true; favoritesError.value = '';
  try {
    const result = await api<{ items: string[]; images: { id: string }[] }>(favoritePath);
    if (generation !== current) return;
    emojiFavorites.value = result.items;
    favoriteImages.value = result.images;
    favoritesReady.value = true;
  } catch (failure) {
    if (generation === current) { favoritesReady.value = false; favoritesError.value = (failure as Error).message; }
  } finally { if (generation === current) favoritesLoading.value = false; }
}

/** 打开面板即重新获取账号的字符及图片收藏；管理中的写操作会在成功后刷新。 */
export function readFavorites() {
  if (!favoritesSaving.value) return refresh(++generation);
}

/** 同一会话串行提交收藏变更。返回时重新读取，以同步所有已展开的选择器。 */
export async function writeFavorite(path: string, method: 'PUT' | 'DELETE', image?: string) {
  if (favoritesSaving.value) return false;
  const current = ++generation;
  favoritesSaving.value = true; favoritesLoading.value = false; favoritesError.value = '';
  try {
    await api(favoritePath + path, { method, ...(image ? { body: JSON.stringify({ image }) } : {}) });
    if (generation !== current) return false;
    await refresh(current);
    return true;
  } catch (failure) {
    if (generation === current) favoritesError.value = (failure as Error).message;
    return false;
  } finally { if (generation === current) favoritesSaving.value = false; }
}

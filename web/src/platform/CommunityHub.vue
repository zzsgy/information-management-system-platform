<script setup lang="ts">
import { computed, ref } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import CommunityForum from "./CommunityForum.vue";
import CommunityLibrary from "./CommunityLibrary.vue";
import "./communityHub.css";
import "./blogEditor.css";

/** 三个版面共用平台入口，哈希参数保留工作台返回、浏览器后退及文章直达能力。 */
const props = defineProps<{ route: string }>();
/** 搜索值随同事圈筛选同步，回车时立即读取第一页。 */
const search = ref("");
const forum = ref<InstanceType<typeof CommunityForum>>();
const params = computed(() => new URLSearchParams(props.route.split("?")[1]));
const sections = [
  { id: "forum", label: "同事圈", icon: "message" },
  { id: "polls", label: "投票", icon: "chart" },
  { id: "blogs", label: "博客圈", icon: "file" },
] as const;
const section = computed(
  () =>
    sections.find((s) => s.id === params.value.get("section")) ?? sections[0],
);
const detailId = computed(
  () =>
    params.value.get(section.value.id === "polls" ? "poll" : "article") || "",
);
</script>
<template>
  <div class="community-hub">
    <header class="forum-header forum-card hub-header">
      <div class="forum-brand">
        <span class="forum-logo"><Icon name="message" :size="25" /></span>
        <div>
          <h1>百林社区</h1>
        </div>
      </div>
      <form v-if="section.id === 'forum'" role="search" class="forum-search" @submit.prevent="forum?.submitSearch()">
        <Icon name="search" :size="17" /><input v-model="search" type="search" maxlength="100" aria-label="搜索社区动态" placeholder="搜索同事圈动态" />
      </form>
      <nav aria-label="百林社区版面" class="hub-tabs">
        <a
          v-for="s in sections"
          :key="s.id"
          :href="
            s.id === 'forum' ? '#/community' : '#/community?section=' + s.id
          "
          :aria-current="section.id === s.id ? 'page' : undefined"
        >
          <Icon :name="s.icon" :size="16" />{{ s.label }}
        </a>
      </nav>
    </header>
    <KeepAlive
      ><CommunityForum ref="forum" v-model:search="search" v-if="section.id === 'forum'" :post-id="params.get('post') || ''" />
      <CommunityLibrary
        v-else
        :key="section.id"
        :section="section.id"
        :article="detailId"
      />
    </KeepAlive>
  </div>
</template>

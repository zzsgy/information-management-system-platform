<script setup lang="ts">
import { computed } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import CommunityForum from "./CommunityForum.vue";
import CommunityLibrary from "./CommunityLibrary.vue";
import "./communityHub.css";
import "./blogEditor.css";

/** 三个版面共用平台入口，哈希参数保留工作台返回、浏览器后退及文章直达能力。 */
const props = defineProps<{ route: string }>();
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
      ><CommunityForum v-if="section.id === 'forum'" :post-id="params.get('post') || ''" />
      <CommunityLibrary
        v-else
        :key="section.id"
        :section="section.id"
        :article="detailId"
      />
    </KeepAlive>
  </div>
</template>

<script setup lang="ts">
/** 大屏公用的线条图标，沿用按钮的文字颜色与无障碍名称。 */
defineProps<{ name: string }>();
const icons: Record<string, string> = {
  home: "M3 12 12 3l9 9m-16-2v11h5v-7h4v7h5V10",
  play: "M6 4l13 8-13 8z",
  pause: "M8 5v14m8-14v14",
  sun: "M12 2v2m7 1-1.5 1.5M22 12h-2m-1 7-1.5-1.5M12 22v-2M5 19l1.5-1.5M2 12h2m1-7 1.5 1.5M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0",
  moon: "M20.5 14A9 9 0 0 1 10 3a9.3 9.3 0 1 0 10.5 11Z",
  max: "M4 9V4h5m6 0h5v5m0 6v5h-5M9 20H4v-5",
  min: "M9 4v5H4m11-5v5h5m0 6h-5v5M9 20v-5H4",
  sound: "M11 4 6 9H3v6h3l5 5ZM15 8a6 6 0 0 1 0 8M18 5a10 10 0 0 1 0 14",
  mute: "M11 4 6 9H3v6h3l5 5ZM16 9l6 6m0-6-6 6",
  next: "m9 5 7 7-7 7",
  prev: "m15 5-7 7 7 7",
  close: "m6 6 12 12M6 18 18 6",
  reset: "M3 4v6h6M3.2 10a9 9 0 1 1 1.6 7",
  step: "m4 5 11 7-11 7zM19 5v14",
  search: "M16.5 10.5a6.5 6.5 0 1 1-13 0 6.5 6.5 0 0 1 13 0ZM15 15l6 6",
  warn: "m11 4-9 15q-.5 1 1 1h18q1 0 1-1L13 4q-1-2-2 0ZM12 9v4m0 3v.3",
  ok: "M4 13l5 5L20 6",
  expand: "M7 17 18 6M8 6h10v10",
  arr: "M3 12h17m-6-6 6 6-6 6",
  down: "M12 3v17m-6-6 6 6 6-6",
  doc: "M5 3h10l4 4v14H5zM9 11h6m-6 4h4M14 3v5h5",
  store: "m2 9 10-6 10 6v12H2ZM7 21V11h10v10m-10-6h10",
  cart: "M2 4h3l3 12h11l2-8H6m3 12h.5m8.5 0h.5",
  flow: "M3 4h6v6H3zm12 10h6v6h-6zM6 10v7h9m1-10h4m-2-2v4",
  information: "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM12 11v5m0-9v.25",
};
</script>
<template>
  <svg
    class="ico"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    stroke-width="1.7"
    stroke-linejoin="round"
    stroke-linecap="round"
    aria-hidden="true"
  >
    <path :d="icons[name]" />
  </svg>
</template>

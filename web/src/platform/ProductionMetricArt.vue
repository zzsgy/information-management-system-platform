<script setup lang="ts">
/** 指标类型决定装饰图案，数量始终由经营大屏的真实批次记录计算。 */
defineProps<{ kind: string }>();
</script>
<template>
  <span class="metric-art" aria-hidden="true">
    <svg
      v-if="kind === 'active'"
      width="100%"
      height="100%"
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 132 82"
      aria-hidden="true"
      focusable="false"
      fill="none"
      stroke="#54e3e3"
      stroke-width="1.45"
      stroke-linejoin="round"
      stroke-linecap="round"
    >
      <g stroke-opacity=".15" stroke-width=".85">
        <path
          d="m8 65 28 12 77-33M19 74l78-34M31 79l78-34M9 62l35 15m-17-24 46 20m-32-27 47 20m-30-27 46 20"
        />
      </g>
      <g stroke-opacity=".6">
        <path d="M29 32v-7h6m67 29h-6v6" stroke-width="1" />
        <path d="M88 43h6V27h12m-5-2v4m3-4v4" />
      </g>
      <path
        d="M45 30c0-7 9-12 21-12s21 5 21 12v19c0 6-9 11-21 11S45 55 45 49Z"
        fill="#54e3e3"
        fill-opacity=".09"
      />
      <ellipse cx="66" cy="29" rx="21" ry="8" />
      <path d="M46 45c4 8 32 13 41 1M51 55v12l3 1 2-10m21 1v9l3-1 2-12" />
      <path d="M60 20v-7c0-1 3-2 6-2s6 1 6 2v7" />
      <ellipse cx="66" cy="13" rx="6" ry="2.1" />
      <path d="M63 10V7h6v3m-18 14-5-4v-5h-9m4-2v4m3-4v4" />
      <path d="M50 33v12m3-10v7m30-6v8" stroke-opacity=".48" />
      <path
        d="M65 37v12m-7-3 7 3 8-4"
        stroke-dasharray="2 2"
        stroke-opacity=".62"
      />
      <g stroke-opacity=".5">
        <path d="M92 13h8m-4-4v8" />
        <circle cx="33" cy="53" r="1.2" fill="#54e3e3" />
      </g>
    </svg>
    <svg
      v-if="kind === 'stored'"
      width="100%"
      height="100%"
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 132 82"
      aria-hidden="true"
      focusable="false"
      fill="none"
      stroke="#76aaff"
      stroke-width="1.45"
      stroke-linejoin="round"
      stroke-linecap="round"
    >
      <g stroke-opacity=".15" stroke-width=".85">
        <path
          d="m8 65 28 12 77-33M19 74l78-34M31 79l78-34M9 62l35 15m-17-24 46 20m-32-27 47 20m-30-27 46 20"
        />
      </g>
      <g stroke-width="1" stroke-opacity=".55">
        <path d="M26 33v-7h6m64 29h7v-6" />
        <path d="M99 15h7m-3.5-3.5v7" />
      </g>
      <path d="m34 45 34-15 33 14-34 16Z" fill="#76aaff" fill-opacity=".07" />
      <path d="m34 45 33 15 34-16v5L67 65 34 50z" />
      <path d="m41 55 26 12 29-13m-55-4v5m26 9v4m29-18v4" opacity=".58" />
      <path d="m39 30 23-10 25 10-23 11Z" fill="#76aaff" fill-opacity=".2" />
      <path d="M39 30v14l25 11V41z" fill="#76aaff" fill-opacity=".09" />
      <path d="m64 41 23-11v14L64 55Z" fill="#76aaff" fill-opacity=".05" />
      <path
        d="m48 26 25 11v6l6-2.8v-5.5L54 23.6"
        fill="#76aaff"
        fill-opacity=".2"
      />
      <path d="m44 40 8 3.4m-8 .3 5.6 2.4" stroke-opacity=".66" />
      <g stroke-opacity=".83"><path d="m88 20 6 3 7-3M94 11v12" /></g>
    </svg>
    <svg
      v-if="kind === 'qc'"
      width="100%"
      height="100%"
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 132 82"
      aria-hidden="true"
      focusable="false"
      fill="none"
      stroke="#b8a7ff"
      stroke-width="1.45"
      stroke-linejoin="round"
      stroke-linecap="round"
    >
      <g stroke-opacity=".15" stroke-width=".85">
        <path
          d="m8 65 28 12 77-33M19 74l78-34M31 79l78-34M9 62l35 15m-17-24 46 20m-32-27 47 20m-30-27 46 20"
        />
      </g>
      <g stroke-width="1" stroke-opacity=".52">
        <path d="M25 31v-7h6m64 33h7v-6" />
        <path d="M95 12h8m-4-4v8" />
      </g>
      <path
        d="M47 11h17v4h-3v13l14 25c2.5 4 1 7-3.5 7H40c-4.5 0-5.5-3-3.5-7l14-25V15H47Z"
        fill="#b8a7ff"
        fill-opacity=".055"
      />
      <path
        d="M41 46c4-4 8 3 15-.5s11-2 13-1l4.2 8.2c1.7 3.3.5 4.8-2.4 4.8H40.8c-2.6 0-3.3-1.2-2.2-3.7Z"
        fill="#b8a7ff"
        fill-opacity=".17"
        stroke-opacity=".6"
      />
      <path d="M52 15h8m-5 4v9l-4 7m11-4 3 5M42 60l3 2h23l3-2" opacity=".66" />
      <g stroke-opacity=".9">
        <path
          d="m77 23 11 1-.4 3.4-2.7-.2-2.7 25.3c-.4 4.3-7.2 4-6.8-.6l2.7-25.2-1.5-.1z"
          fill="#b8a7ff"
          fill-opacity=".07"
        />
        <path
          d="m78.5 39 4.8.4-1.3 11.9c-.3 3.4-5.1 3.2-4.7-.3Z"
          fill="#b8a7ff"
          fill-opacity=".19"
          stroke-width=".8"
        />
      </g>
      <circle cx="54" cy="49" r="1.2" stroke-opacity=".75" />
      <circle cx="48" cy="52" r="1" fill="#b8a7ff" stroke="none" />
    </svg>
    <svg
      v-if="kind === 'attention'"
      width="100%"
      height="100%"
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 132 82"
      aria-hidden="true"
      focusable="false"
      fill="none"
      stroke="#ff9876"
      stroke-width="1.45"
      stroke-linejoin="round"
      stroke-linecap="round"
    >
      <g fill="#ff9876" fill-opacity=".03">
        <ellipse cx="66" cy="43" rx="42" ry="29" stroke-opacity=".19" />
        <ellipse cx="66" cy="43" rx="33" ry="22" stroke-opacity=".36" />
      </g>
      <ellipse
        cx="66"
        cy="43"
        rx="24"
        ry="15"
        stroke-dasharray="3 4"
        stroke-opacity=".48"
      />
      <g stroke-opacity=".55" stroke-width="1">
        <path
          d="M18 43h12m72 0h12M66 8v10m0 50v7M30 21l7 5m60 34 6 4M29 65l6-4m64-35 5-4"
        />
      </g>
      <path d="M33 55c-4-7-3-16 2-22m51-10c6 3 10 8 12 13" stroke-width="2.2" />
      <path
        d="m69 24 15 26c.9 1.7.1 3.5-2 3.5H52c-2.1 0-3-1.8-2-3.5l15-26a2.2 2.2 0 0 1 4 0Z"
        fill="#ff9876"
        fill-opacity=".15"
      />
      <path d="M67 32v9" stroke-width="2.5" />
      <circle cx="67" cy="46.8" r="1.35" stroke="none" fill="#ff9876" />
      <path d="M95 25l6-5h9" stroke-opacity=".55" />
      <circle cx="111" cy="20" r="1.5" fill="#ff9876" stroke="none" />
    </svg>
  </span>
</template>

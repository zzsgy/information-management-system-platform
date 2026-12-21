<script setup lang="ts">
import { computed, onActivated, onDeactivated, ref } from "vue";
import { api } from "./api";

/** 工作台时段表情。清晨和午后用笑脸，正午戴墨镜，夜间换成月亮。 */
const props = defineProps<{ hour: number; userId?: string }>();
const conditions = {
  clear: "晴",
  cloud: "多云",
  rain: "有雨",
  snow: "有雪",
  storm: "雷雨",
  fog: "有雾",
};
type Condition = keyof typeof conditions;
const weather = ref<Condition>(),
  tip = ref(""),
  busy = ref(false);
const dialog = ref<HTMLDialogElement>();
const enabled = ref(false);
let clock: number | undefined,
  generation = 0,
  next = 0;
/** 偏好仅在当前浏览器按账号保存，不保存坐标。 */
function key() {
  return "ims-local-weather:" + props.userId;
}
function toggle() {
  enabled.value = !enabled.value;
  try {
    localStorage.setItem(key(), enabled.value ? "1" : "0");
  } catch {
    /* 禁止存储时仅当前会话生效。 */
  }
  if (enabled.value) void refresh();
  else {
    generation++;
    busy.value = false;
    weather.value = undefined;
    tip.value = "";
    next = 0;
  }
}
/** 用户开启后再申请浏览器授权，先粗化到十分之一度，后台页面不主动请求。 */
async function refresh() {
  if (busy.value || !enabled.value || document.hidden) return;
  const id = ++generation;
  busy.value = true;
  next = Date.now() + 3600000;
  try {
    const coords = await new Promise<GeolocationCoordinates>(
      (resolve, reject) =>
        navigator.geolocation.getCurrentPosition(
          (p) => resolve(p.coords),
          reject,
          { enableHighAccuracy: false, timeout: 8000, maximumAge: 1800000 },
        ),
    );
    if (id !== generation) return;
    const lat = Math.round(coords.latitude * 10),
      lon = Math.round(coords.longitude * 10);
    const code = await api<Condition | null>(
      `/portal/home/weather?lat=${lat}&lon=${lon}`,
      {},
      false,
    );
    if (id !== generation) return;
    weather.value = code ?? undefined;
    tip.value = code
      ? "附近天气预报 · " + conditions[code]
      : "暂时无法获取天气，已按时段显示。";
  } catch {
    if (id === generation) {
      weather.value = undefined;
      tip.value = "无法获取位置或天气，请检查浏览器定位权限。当前按时段显示。";
    }
  } finally {
    if (id === generation) busy.value = false;
  }
}
onActivated(() => {
  try {
    enabled.value = localStorage.getItem(key()) === "1";
  } catch {
    /* 首次默认关闭。 */
  }
  const update = () => {
    if (Date.now() >= next) void refresh();
  };
  update();
  clock = window.setInterval(update, 60000);
});
onDeactivated(() => {
  window.clearInterval(clock);
  generation++;
  if (busy.value) next = 0;
  busy.value = false;
  dialog.value?.close();
});
const night = computed(() => props.hour >= 18 || props.hour < 5);
const noon = computed(() => props.hour >= 11 && props.hour < 14);
</script>

<template>
  <button
    type="button"
    class="welcome-face"
    aria-label="天气表情设置"
    :title="(weather ? conditions[weather] + ' · ' : '') + '点击设置天气表情'"
    @click="dialog?.showModal()"
  >
    <svg
      viewBox="0 0 72 72"
      fill="none"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <defs>
        <linearGradient id="day-glow" x1="0" y1="0" x2=".2" y2="1">
          <stop stop-color="#fff49b" />
          <stop offset="1" stop-color="#ffb638" />
        </linearGradient>
      </defs>
      <g v-if="night">
        <path
          d="M49 7a29 29 0 1 0 15 42C38 54 29 23 49 7Z"
          fill="url(#day-glow)"
          stroke="#f8ad40"
          stroke-width="1.4"
        />
        <path
          d="M14 35q3 5 6 0m6-2q4 5 7-1m-12 11q5 5 10-1"
          stroke="#734628"
          stroke-width="2.4"
        />
        <path
          d="m54 12 2.7 8 7.3 2.6-7.3 2.6-2.7 8-2.7-8-7.3-2.6 7.3-2.6Z"
          fill="#ffd354"
        />
        <circle cx="63" cy="36" r="2" fill="#f7ae3d" />
      </g>
      <g v-else>
        <path
          v-for="i in 12"
          :key="i"
          :transform="'rotate(' + i * 30 + ' 36 36)'"
          d="M36 3v5"
          stroke="#ffae34"
          stroke-width="4"
        />
        <circle
          cx="36"
          cy="36"
          r="23"
          fill="url(#day-glow)"
          stroke="#ffb13a"
          stroke-width="1.6"
        />
        <ellipse
          v-for="x in [22, 50]"
          :key="x"
          :cx="x"
          cy="41"
          rx="4.5"
          ry="3"
          fill="#ff8464"
          opacity=".85"
        />
        <path
          v-if="noon"
          fill="#36415b"
          d="M16 28h40v4h-2q-1 10-9 9-7 0-8-10h-2q-1 10-8 10-8 0-9-9h-2Z"
        />
        <path
          v-else-if="hour < 11"
          d="M23 34q4-8 8 0m10 0q4-8 8 0"
          stroke="#673c24"
          stroke-width="3"
        />
        <g v-else fill="#673c24">
          <ellipse cx="27" cy="33" rx="2.5" ry="3.8" />
          <path
            d="M41 34q4-7 8 0"
            stroke="#673c24"
            fill="none"
            stroke-width="3"
          />
        </g>
        <path d="M30 43q6 9 12 0" stroke="#723822" stroke-width="2.8" />
      </g>
      <g v-if="weather && weather !== 'clear'">
        <path
          d="M36 60a7 7 0 0 1 1-14 11 11 0 0 1 21-1 8 8 0 1 1 3 15Z"
          fill="#f0f7ff"
          stroke="#78a3c9"
          stroke-width="1.8"
        />
        <path
          v-if="weather === 'rain'"
          d="m40 63-2 5m12-5-2 5m12-5-2 5"
          stroke-width="3"
          stroke="#499ddb"
        />
        <path
          v-if="weather === 'storm'"
          d="M50 52h8l-6 8h5l-13 11 4-9h-5Z"
          fill="#ffb731"
          stroke="#e79823"
        />
        <path
          v-if="weather === 'snow'"
          d="M40 62v8m-4-4h8m10-4v8m-4-4h8"
          stroke="#479bd4"
          stroke-width="2"
        />
        <path
          v-if="weather === 'fog'"
          d="M33 64h30m-25 5h20"
          stroke="#829caf"
          stroke-width="2"
        />
      </g>
    </svg>
  </button>
  <dialog class="weather-pop" ref="dialog" aria-label="天气表情">
    <h2>天气表情</h2>
    <p>
      开启后，浏览器会请求定位。位置先在本机粗略到
      0.1°，再由平台查询附近的天气预报。关闭后只按时段显示。
    </p>
    <p v-if="enabled" role="status">{{ busy ? "正在获取附近天气…" : tip }}</p>
    <small
      >天气预报来自
      <a href="https://api.met.no/" target="_blank" rel="noreferrer"
        >MET Norway</a
      >，按
      <a
        href="https://creativecommons.org/licenses/by/4.0/"
        target="_blank"
        rel="noreferrer"
        >CC BY 4.0</a
      >
      转为表情。</small
    >
    <footer>
      <button class="secondary" @click="dialog?.close()">关闭</button
      ><button class="primary" @click="toggle">
        {{ enabled ? "停用天气" : "开启定位天气" }}
      </button>
    </footer>
  </dialog>
</template>

<style scoped>
.welcome-face {
  cursor: pointer;
  border: none;
  padding: 0;
  display: grid;
  place-items: center;
  flex: none;
  width: clamp(54px, 5cqw, 68px);
  aspect-ratio: 1;
  border-radius: 30%;
  background: color-mix(in srgb, var(--surface) 70%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--line) 60%, transparent);
}
.welcome-face svg {
  width: 84%;
}
.weather-pop {
  width: min(410px, 92vw);
  border: 1px solid var(--line);
  border-radius: 16px;
  padding: 24px;
  background: var(--surface);
  color: var(--ink);
  line-height: 1.7;
}
.weather-pop::backdrop {
  background: #10172455;
}
.weather-pop h2 {
  font-size: 19px;
  margin: 0;
}
.weather-pop p {
  margin: 12px 0;
}
.weather-pop small {
  color: var(--text-secondary);
}
.weather-pop a {
  color: var(--brand);
}
.weather-pop footer {
  margin-top: 20px;
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>

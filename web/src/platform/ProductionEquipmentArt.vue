<script setup lang="ts">
import { useId } from "vue";

/** 图形用于区分产品路线，不表示现场设备或仪表实时状态。 */
defineProps<{ kind: "white" | "finished" | "affinity" | "hap" }>();
// 四条路线同时展示时避免各 SVG 渐变和部件的 ID 冲突。
const id = "plant-" + useId() + "-";
const paint = (name: string) => "url(#" + id + name + ")";
const part = (name: string) => "#" + id + name;
</script>

<template>
  <svg
    viewBox="0 0 108 112"
    fill="none"
    stroke-linejoin="round"
    stroke-linecap="round"
    aria-hidden="true"
    focusable="false"
  >
    <defs>
      <linearGradient :id="id + 'steel'">
        <stop stop-color="#556b77" />
        <stop offset=".055" stop-color="#889fab" />
        <stop offset=".20" stop-color="#d4e3e9" />
        <stop offset=".29" stop-color="#f3f9fb" />
        <stop offset=".44" stop-color="#b5c9d3" />
        <stop offset=".69" stop-color="#829ba9" />
        <stop offset=".87" stop-color="#58707e" />
        <stop offset=".966" stop-color="#99aeb8" />
        <stop offset="1" stop-color="#667d89" />
      </linearGradient>
      <linearGradient :id="id + 'chrome'">
        <stop stop-color="#405967" />
        <stop offset=".15" stop-color="#c5dce3" />
        <stop offset=".34" stop-color="#ffffff" />
        <stop offset=".54" stop-color="#8eaab7" />
        <stop offset=".78" stop-color="#425b68" />
        <stop offset="1" stop-color="#9bb6c1" />
      </linearGradient>
      <linearGradient :id="id + 'enamel'">
        <stop stop-color="#096870" />
        <stop offset=".16" stop-color="#30bcb8" />
        <stop offset=".29" stop-color="#89e5db" />
        <stop offset=".44" stop-color="#3bc4bc" />
        <stop offset=".74" stop-color="#0b8b89" />
        <stop offset=".91" stop-color="#11666b" />
        <stop offset="1" stop-color="#38a3a4" />
      </linearGradient>
      <linearGradient :id="id + 'top'" x1="0" x2=".95" y1="0" y2=".36">
        <stop stop-color="#829aa7" />
        <stop offset=".38" stop-color="#e8f1f5" />
        <stop offset=".68" stop-color="#c4d6de" />
        <stop offset="1" stop-color="#8096a2" />
      </linearGradient>
      <linearGradient :id="id + 'shade'" x2="0" y2="1">
        <stop stop-color="#183344" stop-opacity=".42" />
        <stop offset=".16" stop-color="#173342" stop-opacity="0" />
        <stop offset=".5" stop-color="#183344" stop-opacity="0" />
        <stop offset="1" stop-color="#152b3e" stop-opacity=".36" />
      </linearGradient>
      <linearGradient :id="id + 'lower'" x1=".28" y1="0" x2=".44" y2="1">
        <stop stop-color="#d7e6eb" />
        <stop offset=".6" stop-color="#8198a4" />
        <stop offset="1" stop-color="#384e5b" />
      </linearGradient>
      <g :id="id + 'support'">
        <path
          d="M-5 0Q0-2 5 0V2Q0 5-5 2Z"
          :fill="paint('steel')"
          stroke="#465b66"
          stroke-width=".8"
        />
        <path
          d="M-3-22H3V0Q0 2-3 0Z"
          :fill="paint('chrome')"
          stroke="#425f6c"
          stroke-width=".5"
        />
      </g>
      <g :id="id + 'clamp'">
        <path
          d="M-5 0V4Q0 7 5 4V0Q0 2-5 0Z"
          :fill="paint('chrome')"
          stroke="#415e6d"
          stroke-width=".75"
        />
        <path d="M-4 1Q0 3 4 1" stroke="#d5e5ec" stroke-width=".8" />
      </g>
      <g :id="id + 'motor'">
        <path
          d="M-13-5V0C-13 5 13 5 13 0V-5"
          :fill="paint('chrome')"
          stroke="#364c5a"
        />
        <ellipse
          cy="-5"
          rx="13"
          ry="3.4"
          :fill="paint('top')"
          stroke="#587080"
          stroke-width=".9"
        />
        <path
          d="M-7-16V-5Q0-1 7-5V-16"
          :fill="paint('steel')"
          stroke="#526a77"
        />
        <path
          d="M-10-23V-11C-10-7 10-7 10-11V-23"
          :fill="paint('enamel')"
          stroke="#245860"
        />
        <path
          d="M-7-21V-12M-3-20V-11M1-20V-11M5-20V-11M8-21V-12"
          stroke="#174755"
          stroke-width="1.6"
          opacity=".68"
        />
        <path
          d="M-10-24V-21C-10-17 10-17 10-21V-24"
          :fill="paint('steel')"
          stroke="#425d69"
          stroke-width=".9"
        />
        <ellipse
          cy="-24"
          rx="10"
          ry="2.8"
          :fill="paint('top')"
          stroke="#7b929e"
          stroke-width=".85"
        />
      </g>
      <g :id="id + 'port'">
        <ellipse
          cx="1.5"
          cy="2"
          rx="8.6"
          ry="8.1"
          fill="#273f50"
          opacity=".42"
        />
        <circle
          r="8"
          :fill="paint('chrome')"
          stroke="#435967"
          stroke-width=".75"
        />
        <circle r="5.9" fill="#344b59" stroke="#e2eef2" stroke-width=".7" />
        <circle r="4" fill="#5b7786" />
        <path
          d="M-3.4 0a3.4 3.4 0 014.6-3.2"
          stroke="#afc8d2"
          stroke-width="1.5"
        />
      </g>
      <g :id="id + 'tank'">
        <path
          d="M0 43C0 69 72 69 72 43Z"
          :fill="paint('lower')"
          stroke="#526975"
        />
        <path
          d="M0 0H72V44C72 59 0 59 0 44Z"
          :fill="paint('steel')"
          stroke="#58717d"
          stroke-width=".85"
        />
        <path
          d="M.5 2C.5 17 71.5 17 71.5 2V44C71.5 59 .5 59 .5 44Z"
          :fill="paint('shade')"
        />
        <path
          d="M0 42C0 57 72 57 72 42V45C72 60 0 60 0 45Z"
          :fill="paint('chrome')"
          stroke="#4f6572"
          stroke-width="1"
        />
        <path d="M1 42C3 56 69 56 71 42" stroke="#dcebef" stroke-width=".9" />
        <path
          d="M0 0C0 15 72 15 72 0V5C72 20 0 20 0 5Z"
          :fill="paint('enamel')"
          stroke="#395d63"
          stroke-width=".7"
        />
        <ellipse
          cx="36"
          rx="36"
          ry="11.2"
          :fill="paint('top')"
          stroke="#617b89"
        />
        <path d="M1 0C1 14 71 14 71 0" stroke="#f0f8fa" stroke-width="1.65" />
        <ellipse
          cx="36"
          cy="-.3"
          rx="30"
          ry="8.3"
          stroke="#617e8c"
          stroke-width=".85"
          opacity=".7"
        />
        <path d="M17 18V49" stroke="#fff" stroke-width="1.5" opacity=".21" />
      </g>
      <g :id="id + 'tower'">
        <use :href="part('support')" x="7" y="77" />
        <use :href="part('support')" x="29" y="77" />
        <path
          d="M0 5C0-9 36-9 36 5V63C36 77 0 77 0 63Z"
          :fill="paint('steel')"
          stroke="#536d7d"
        />
        <path
          d="M.5 5C.5-8 35.5-8 35.5 5C34 12 2 12 .5 5Z"
          :fill="paint('top')"
        />
        <path
          d="M0 5C0 12 36 12 36 5V10C36 18 0 18 0 10Z"
          :fill="paint('enamel')"
          stroke="#356369"
          stroke-width=".75"
        />
        <path d="M.5 5C.5 12 35.5 12 35.5 5" stroke="#fff" opacity=".88" />
        <path
          d="M0 38C0 45 36 45 36 38V41C36 48 0 48 0 41ZM0 59C0 66 36 66 36 59V62C36 69 0 69 0 62Z"
          :fill="paint('chrome')"
          stroke="#506874"
          stroke-width=".8"
        />
        <path
          d="M6 14V37M6 46V58"
          stroke="#f3f8fa"
          stroke-width="1.7"
          opacity=".45"
        />
        <use :href="part('port')" transform="translate(20 27) scale(.73)" />
      </g>
    </defs>
    <g v-if="kind === 'white'">
      <use :href="part('support')" x="27" y="101" />
      <use :href="part('support')" x="71" y="104" />
      <use :href="part('support')" x="50" y="98" />
      <path
        d="M16 76H9Q5 76 5 72V29Q5 21 13 21H24Q29 21 29 26V36"
        stroke="#415c69"
        stroke-width="6"
      />
      <path
        d="M16 75H10Q5 75 5 70V29Q5 20 12 20H23Q29 20 29 26V36"
        stroke="#adc6cf"
        stroke-width="3.6"
      />
      <path d="M4 69V29Q4 19 13 19H23" stroke="#f0f7fa" stroke-width="1.1" />
      <use :href="part('clamp')" transform="translate(5 46) scale(.85)" />
      <use :href="part('tank')" x="14" y="33" />
      <use :href="part('motor')" x="50" y="31" />
      <path
        d="M23 29V34Q29 38 35 34V29Q29 31 23 29"
        :fill="paint('chrome')"
        stroke="#4f6572"
      />
      <path d="M29 30V26" stroke="#829da9" stroke-width="4.3" />
      <path
        d="M72 34V23Q72 17 79 17H92Q99 17 99 24V72Q99 79 92 79H86"
        stroke="#395967"
        stroke-width="7"
      />
      <path
        d="M72 34V23Q72 16 79 16H92Q99 16 99 24V72Q99 78 92 78H86"
        stroke="#4dbfba"
        stroke-width="4.5"
      />
      <path
        d="M71 33V23Q71 15 79 15H92Q98 15 98 23V71"
        stroke="#b5f2ec"
        stroke-width="1.2"
      />
      <use :href="part('clamp')" x="72" y="30" />
      <use :href="part('clamp')" x="99" y="42" />
      <use :href="part('clamp')" x="99" y="58" />
      <use :href="part('port')" x="58" y="66" />
      <path d="M78 50V75" stroke="#415b68" stroke-width="4.6" />
      <path d="M78 50V74" stroke="#d4ecf1" stroke-width="1.5" />
    </g>
    <g v-else-if="kind === 'finished'">
      <use :href="part('tower')" x="11" y="18" />
      <use :href="part('tower')" x="58" y="27" />
      <path
        d="M29 17V11Q29 4 36 4H69Q76 4 76 11V26"
        stroke="#436471"
        stroke-width="7"
      />
      <path
        d="M29 17V11Q29 4 36 4H69Q76 4 76 11V26"
        stroke="#abbfc9"
        stroke-width="4.4"
      />
      <path
        d="M28 16V10Q28 3 36 3H68Q75 3 75 11V24"
        stroke="#eef8fa"
        stroke-width="1.25"
      />
      <use :href="part('clamp')" x="29" y="14" />
      <use :href="part('clamp')" x="76" y="23" />
      <path
        d="M19 68H10Q5 68 5 74V83Q5 89 11 89H47Q52 89 52 83V69Q52 63 58 63H67M94 45H98Q103 45 103 51V79Q103 86 96 86H94"
        stroke="#35616c"
        stroke-width="6.7"
      />
      <path
        d="M19 68H10Q5 68 5 74V83Q5 89 11 89H47Q52 89 52 83V69Q52 63 58 63H67M94 45H98Q103 45 103 51V79Q103 86 96 86H94"
        stroke="#28b4b1"
        stroke-width="4.5"
      />
      <path
        d="M18 67H10Q4 67 4 74V82Q4 88 11 88H46Q51 88 51 83V69Q51 62 58 62H67M94 44H98Q102 44 102 51V79"
        stroke="#aeebe5"
        stroke-width="1.2"
      />
      <use :href="part('clamp')" x="52" y="73" />
      <use :href="part('clamp')" x="103" y="64" />
      <use :href="part('port')" transform="translate(19 68) scale(.56)" />
      <use :href="part('port')" transform="translate(67 63) scale(.56)" />
    </g>
    <g v-else-if="kind === 'affinity'">
      <use :href="part('support')" x="49" y="93" />
      <use :href="part('support')" x="87" y="94" />
      <path
        d="M38 38C38 3 96 3 96 38Z"
        :fill="paint('steel')"
        stroke="#607c87"
      />
      <path
        d="M50 21Q58 13 68 14"
        stroke="#fff"
        stroke-width="2"
        opacity=".65"
      />
      <path
        d="M59 8V15Q67 19 75 15V8Z"
        :fill="paint('chrome')"
        stroke="#405e6e"
      />
      <ellipse
        cx="67"
        cy="8"
        rx="8.2"
        ry="2.5"
        :fill="paint('top')"
        stroke="#617b89"
      />
      <path
        d="M85 20V14Q85 9 90 9H97Q103 9 103 15V63Q103 69 96 69"
        stroke="#3d5e6c"
        stroke-width="6"
      />
      <path
        d="M85 20V14Q85 9 90 9H97Q103 9 103 15V63Q103 69 96 69"
        stroke="#b7cfd7"
        stroke-width="3.6"
      />
      <use :href="part('clamp')" x="103" y="40" />
      <path
        d="M38 37C38 49 96 49 96 37V72C96 94 38 94 38 72Z"
        :fill="paint('steel')"
        stroke="#556e7b"
      />
      <path
        d="M38 33C38 45 96 45 96 33V39C96 51 38 51 38 39Z"
        :fill="paint('enamel')"
        stroke="#2b5a5e"
      />
      <path
        d="M38 33C38 45 96 45 96 33M38 72C38 84 96 84 96 72"
        stroke="#dcebf0"
        stroke-width="1.8"
      />
      <path d="M38 74C38 86 96 86 96 74" stroke="#415867" stroke-width="1.6" />
      <use :href="part('port')" transform="translate(72 61) scale(1.13)" />
      <use :href="part('tower')" transform="translate(5 47) scale(.85 .74)" />
      <path
        d="M20 46V24Q20 17 27 17H39Q45 17 45 24V28"
        stroke="#3c6070"
        stroke-width="6.7"
      />
      <path
        d="M20 46V24Q20 17 27 17H39Q45 17 45 24V28"
        stroke="#25b8b0"
        stroke-width="4.7"
      />
      <path
        d="M19 45V24Q19 16 27 16H39Q44 16 44 24V28"
        stroke="#b7ede5"
        stroke-width="1.3"
      />
      <use :href="part('clamp')" x="20" y="41" />
      <use :href="part('clamp')" x="45" y="24" />
      <path d="M34 83H47Q53 83 53 77V59" stroke="#425d68" stroke-width="6.8" />
      <path d="M34 83H47Q53 83 53 77V59" stroke="#8eacbb" stroke-width="4.5" />
      <path d="M34 82H47Q52 82 52 77V59" stroke="#eef6f8" stroke-width="1.2" />
      <use :href="part('clamp')" x="53" y="57" />
    </g>
    <g v-else>
      <path
        d="M12 52H18V99H12ZM70 52H76V99H70Z"
        :fill="paint('chrome')"
        stroke="#435b65"
      />
      <path d="M10 100H20M68 100H78" stroke="#809ba5" stroke-width="3.6" />
      <path
        d="M39 87H50V102Q44 105 39 102Z"
        :fill="paint('chrome')"
        stroke="#4b6270"
      />
      <use :href="part('clamp')" transform="translate(44 98) scale(1.42 1)" />
      <path
        d="M8 49L38 90Q44 94 51 90L80 49Z"
        :fill="paint('steel')"
        stroke="#4f6472"
      />
      <path d="M8 49L38 90Q44 94 51 90L80 49Z" :fill="paint('shade')" />
      <path d="M19 56L41 90L43 90L34 56Z" fill="#e7f1f5" opacity=".56" />
      <path d="M72 56L49 90L47 90L57 56Z" fill="#425866" opacity=".55" />
      <path
        d="M8 24H80V50C80 64 8 64 8 50Z"
        :fill="paint('steel')"
        stroke="#526c79"
      />
      <path
        d="M8 48C8 62 80 62 80 48V52C80 66 8 66 8 52Z"
        :fill="paint('chrome')"
        stroke="#4a636e"
        stroke-width=".9"
      />
      <path
        d="M8 22C8 36 80 36 80 22V28C80 42 8 42 8 28Z"
        :fill="paint('enamel')"
        stroke="#31565c"
      />
      <ellipse
        cx="44"
        cy="22"
        rx="36"
        ry="10.5"
        :fill="paint('top')"
        stroke="#758996"
      />
      <path d="M9 22C10 35 78 35 79 22" stroke="#f9fbfd" stroke-width="1.6" />
      <path
        d="M14 22L33 10Q44 4 55 10L74 22C74 33 14 33 14 22Z"
        :fill="paint('steel')"
        stroke="#728792"
      />
      <path
        d="M37 5V11Q44 15 51 11V5Z"
        :fill="paint('chrome')"
        stroke="#395563"
      />
      <ellipse
        cx="44"
        cy="5"
        rx="7"
        ry="2.1"
        :fill="paint('top')"
        stroke="#748e99"
      />
      <path
        d="M72 18Q72 9 81 9H88Q95 9 95 16V37"
        stroke="#445f6c"
        stroke-width="8"
      />
      <path
        d="M72 18Q72 9 81 9H88Q95 9 95 16V37"
        stroke="#1eb4b0"
        stroke-width="5.7"
      />
      <path
        d="M71 17Q71 8 81 8H88Q94 8 94 16V37"
        stroke="#abebe3"
        stroke-width="1.5"
      />
      <use :href="part('port')" transform="translate(51 47) scale(.8)" />
      <path
        d="M85 35H105V60L98 78V86H92V78L85 60Z"
        :fill="paint('steel')"
        stroke="#4d6473"
      />
      <ellipse
        cx="95"
        cy="35"
        rx="10"
        ry="3"
        :fill="paint('top')"
        stroke="#607782"
      />
      <path
        d="M85 39Q95 44 105 39V43Q95 48 85 43Z"
        :fill="paint('enamel')"
        stroke="#37666d"
        stroke-width=".8"
      />
      <use :href="part('clamp')" x="95" y="83" />
    </g>
  </svg>
</template>

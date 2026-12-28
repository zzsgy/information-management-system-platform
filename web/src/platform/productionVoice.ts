import { onUnmounted, ref, watch } from "vue";
import { announcement, type WallAlert } from "./productionWall";

/** 只有在本机显式启用后才播放。只选本地语音，不把批次信息交给在线语音服务。 */
export function useProductionVoice(){
  const enabled=ref(false),volume=ref(60),mutedUntil=ref(0),status=ref("");
  let context:AudioContext|undefined, timer=0, resume=0, speaking=false;
  let queue:WallAlert[]=[];
  let clip:HTMLAudioElement|undefined;
  function silence(){
    clearTimeout(timer);
    clip?.pause();
    if(speaking)window.speechSynthesis?.cancel();
    speaking=false;
    queue=[];
  }
  function play(items:WallAlert[]){
    if(!enabled.value || !items.length || !context)return;
    queue.push(...items);
    if(speaking || mutedUntil.value>Date.now())return;
    const text=announcement(queue);
    queue=[];
    const ctx=context;
    if(ctx.state!=="running"){status.value="声音已暂停，请点击试听";return;}
    const voice=window.speechSynthesis?.getVoices().find(v=>v.localService && /^zh[-_]CN/i.test(v.lang));
    speaking=true;
    function read(second=false){
      const tone=ctx.createOscillator(),gain=ctx.createGain();
      tone.frequency.value=660;
      tone.connect(gain).connect(ctx.destination);
      gain.gain.setValueAtTime(volume.value/500,ctx.currentTime);
      gain.gain.linearRampToValueAtTime(0,ctx.currentTime+0.4);
      tone.start();tone.stop(ctx.currentTime+0.4);
      const next=()=>{
        if(!speaking)return;
        if(!second)timer=window.setTimeout(()=>read(true),3000);
        else {speaking=false;if(queue.length)play(queue.splice(0));}
      };
      // 单文件演示可内嵌预录试听，正式页面只使用本机语音引擎。
      clip=Array.from(document.querySelectorAll<HTMLAudioElement>("audio[data-phrase]")).find(el=>el.dataset.phrase===text);
      if(clip){
        const audio=clip;
        audio.volume=volume.value/100;
        audio.currentTime=0;
        status.value="中文播报 · "+(second?"2/2":"1/2");
        audio.onended=()=>{if(second)status.value="";next();};
        audio.play().catch(()=>{status.value="语音不可用 · 请检查本机声音";silence();});
        return;
      }
      if(!voice){status.value="仅提示音 · 未找到本地中文语音";tone.onended=next;return;}
      status.value="中文播报 · "+(second?"2/2":"1/2");
      const speech=new SpeechSynthesisUtterance(text);
      speech.voice=voice;speech.lang=voice.lang;speech.volume=volume.value/100;
      speech.onend=()=>{if(second)status.value="";next();};
      speech.onerror=()=>{if(speaking){status.value="语音不可用 · 请检查本机语音";next();}};
      window.speechSynthesis.speak(speech);
    }
    read();
  }
  async function enable(){
    try{
      context??=new AudioContext();
      await context.resume();
      enabled.value=true;status.value="";
      window.speechSynthesis?.getVoices();
    }catch{status.value="浏览器未允许播放";}
  }
  function mute(minutes:number){
    clearTimeout(resume);
    if(minutes) silence();
    mutedUntil.value=minutes?Date.now()+minutes*60000:0;
    if(minutes)resume=window.setTimeout(()=>mute(0),minutes*60000);
    else if(queue.length)play(queue.splice(0));
  }
  function off(){enabled.value=false;silence();clearTimeout(resume);mutedUntil.value=0;status.value="";}
  watch(volume,()=>{if(!volume.value)off();});
  onUnmounted(()=>{off();void context?.close();});
  return {enabled,volume,status,mutedUntil,play,enable,mute,off};
}

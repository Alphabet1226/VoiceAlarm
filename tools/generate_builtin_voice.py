import argparse
import asyncio
import os
import subprocess
import wave
import array
import math
import edge_tts

OUTPUT_DIR = "app/src/main/assets/builtin_voice"
GIRLFRIEND_OUTPUT_DIR = "app/src/girlfriend/assets/builtin_voice"
TEMP_DIR = "/tmp/voice_gen_temp"
VOICE = "zh-CN-XiaoxiaoNeural"
SAMPLE_RATE = 16000

GIRLFRIEND_PHRASES = {
    "gf_0": "又是小葡萄爱老公的一天",
    "gf_1": "老公亲亲小葡萄",
    "gf_2": "小葡萄起床啦，今天也要被老公宠上天",
    "gf_3": "懒虫小葡萄快醒醒，老公在想你啦",
    "gf_4": "再不起床，老公就要来偷亲小葡萄啦",
    "gf_5": "早安小葡萄，今天也要开开心心贴贴哦",
    "gf_6": "报告老公，小葡萄今天也是超级可爱的一天",
    "gf_7": "小葡萄电量已充满，准备出发爱老公",
    "gf_8": "记得喝水水哦，小葡萄要照顾好自己呀",
    "gf_9": "小葡萄辛苦啦，奖励一个大大抱抱",
    "gf_10": "贴贴抱抱，老公最喜欢小葡萄啦",
    "gf_11": "晚安小葡萄，梦里也要和老公贴贴哦",
}

def generate_chime(filename, sample_rate=SAMPLE_RATE):
    duration = 0.6
    total_samples = int(sample_rate * duration)
    samples = array.array('h')
    
    for i in range(total_samples):
        t = i / sample_rate
        val = 0.0
        if t < 0.26:
            env = math.exp(-t * 12.0)
            val = env * (0.6 * math.sin(2 * math.pi * 659.25 * t) + 0.3 * math.sin(2 * math.pi * 1318.5 * t))
        else:
            t2 = t - 0.26
            env = math.exp(-t2 * 9.0)
            val = env * (0.7 * math.sin(2 * math.pi * 880.0 * t2) + 0.25 * math.sin(2 * math.pi * 1760.0 * t2))
            
        sample_val = int(max(-32767, min(32767, val * 24000)))
        samples.append(sample_val)
        
    with wave.open(filename, 'wb') as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(sample_rate)
        w.writeframes(samples.tobytes())

def trim_silence(data, threshold=350, pad_ms=30, sample_rate=SAMPLE_RATE):
    samples = array.array('h', data)
    start = 0
    end = len(samples)
    
    for i in range(len(samples)):
        if abs(samples[i]) > threshold:
            start = i
            break
            
    for i in range(len(samples) - 1, -1, -1):
        if abs(samples[i]) > threshold:
            end = i + 1
            break
            
    pad_samples = int(sample_rate * (pad_ms / 1000.0))
    start = max(0, start - pad_samples)
    end = min(len(samples), end + pad_samples)
    
    return samples[start:end].tobytes()

async def gen_and_process(sem, key, text, output_dir=OUTPUT_DIR):
    async with sem:
        mp3_path = os.path.join(TEMP_DIR, f"{key}.mp3")
        wav_raw_path = os.path.join(TEMP_DIR, f"{key}_raw.wav")
        final_wav_path = os.path.join(output_dir, f"{key}.wav")

        last_err = None
        for attempt in range(3):
            try:
                c = edge_tts.Communicate(text, VOICE)
                await c.save(mp3_path)
                last_err = None
                break
            except Exception as exc:
                last_err = exc
                await asyncio.sleep(1.0 * (attempt + 1))
        if last_err is not None:
            raise last_err
        
        cmd = ["afconvert", "-f", "WAVE", "-d", f"LEI16@{SAMPLE_RATE}", "-c", "1", mp3_path, wav_raw_path]
        subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        
        with wave.open(wav_raw_path, 'rb') as w:
            params = w.getparams()
            raw = w.readframes(w.getnframes())
            trimmed = trim_silence(raw)
            
        with wave.open(final_wav_path, 'wb') as out_w:
            out_w.setparams(params)
            out_w.writeframes(trimmed)

async def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--girlfriend", action="store_true", help="Only generate girlfriend edition clips")
    args = parser.parse_args()

    os.makedirs(TEMP_DIR, exist_ok=True)
    sem = asyncio.Semaphore(2)

    if args.girlfriend:
        os.makedirs(GIRLFRIEND_OUTPUT_DIR, exist_ok=True)
        coroutines = [gen_and_process(sem, k, v, GIRLFRIEND_OUTPUT_DIR) for k, v in GIRLFRIEND_PHRASES.items()]
        print(f"Generating {len(coroutines)} girlfriend voice clips concurrently...")
        await asyncio.gather(*coroutines)
        print("All girlfriend audio clips generated successfully!")
        return

    os.makedirs(OUTPUT_DIR, exist_ok=True)
    
    print("Generating chime...")
    generate_chime(os.path.join(OUTPUT_DIR, "chime.wav"))
    
    tasks_dict = {}
    tasks_dict["prefix"] = "现在时间，"
    
    # 时段
    tasks_dict["p_0"] = "凌晨"
    tasks_dict["p_1"] = "早上"
    tasks_dict["p_2"] = "上午"
    tasks_dict["p_3"] = "中午"
    tasks_dict["p_4"] = "下午"
    tasks_dict["p_5"] = "晚上"
    
    # 小时
    tasks_dict["h_0"] = "12点"
    tasks_dict["h_1"] = "1点"
    tasks_dict["h_2"] = "两点"
    for h in range(3, 13):
        tasks_dict[f"h_{h}"] = f"{h}点"
        
    # 分钟
    tasks_dict["m_0"] = "整"
    for m in range(1, 10):
        tasks_dict[f"m_{m}"] = f"零{m}分"
    for m in range(10, 60):
        tasks_dict[f"m_{m}"] = f"{m}分"
        
    # 后缀
    tasks_dict["tag_wakeup"] = "，起床啦"
    tasks_dict["tag_medicine"] = "，该吃药啦"
    tasks_dict["tag_water"] = "，喝杯温水吧"
    tasks_dict["tag_sleep"] = "，准备休息啦"
    tasks_dict["tag_meeting"] = "，开会时间到啦"
    tasks_dict["tag_default"] = "，时间到啦"
    
    coroutines = [gen_and_process(sem, k, v, OUTPUT_DIR) for k, v in tasks_dict.items()]
    print(f"Generating {len(coroutines)} audio clips concurrently...")
    await asyncio.gather(*coroutines)
    print("All audio clips generated successfully!")

if __name__ == "__main__":
    asyncio.run(main())

#!/usr/bin/env python3
"""Build the bundled kid-friendly lexicon from ECDICT (MIT).

Usage:
    python3 tools/build_lexicon.py /path/to/ecdict.csv app/src/main/assets/lexicon/kid_lexicon.tsv

The output is a small TSV rather than the 66 MB source.  We keep the generator in the
repo so the teaching data can be reviewed and regenerated.  The source CSV is not
committed.
"""
from __future__ import annotations

import csv
import re
import sys
from pathlib import Path

# ---------------------------------------------------------------------------
# Curation tables
# ---------------------------------------------------------------------------

# Explicit deny-list.  A dictionary in a children's product should not surface these.
BANNED = {
    "sex", "sexy", "sexual", "sexy", "porn", "porno", "pussy", "cock", "dick",
    "penis", "vagina", "fuck", "fucked", "fucker", "fucking", "shit", "shitty",
    "ass", "arse", "asshole", "bitch", "whore", "slut", "rape", "raped", "rapist",
    "naked", "nude", "nudity", "boob", "boobs", "tits", "orgasm", "masturbate",
    "condom", "prostitute", "erection", "horny", "seduce", "seduction", "virgin",
    "cocaine", "heroin", "meth", "marijuana", "cannabis", "cigarette", "cigarettes",
    "smoking", "cigar", "vodka", "whiskey", "whisky", "beer", "alcohol", "drunk",
    "opium", "tobacco", "nicotine", "suicide", "murder", "murdered", "corpse",
    "pistol", "rifle", "grenade", "bomb", "terrorism", "terrorist", "massacre",
    "torture", "suicidal", "nigger", "negro", "chink", "faggot", "retard",
    "rape", "abortion", "condom", "drug", "drugs", "weapon", "kill", "killing",
    "killed", "dead", "death", "die", "dying", "blood", "gun", "guns", "war",
    "hate", "hell", "damn", "crap", "piss", "poo", "poop",
}

# Sense fragments that are not appropriate / useful for children.  Senses containing
# any of these are dropped.  Whole entries that end up empty are skipped.
BANNED_SENSE_TERMS = [
    "恶妇", "坏蛋", "下流", "淫", "妓", "娼", "嫖", "流产", "堕胎", "杀", "死亡",
    "死", "尸", "血", "酒", "烟", "毒", "枪", "炮", "妓女", "性交", "性欲", "生殖器",
    "阴茎", "阴道", "睾丸", "乳房", "屁", "屎", "尿", "强奸", "裸", "色情", "赌博",
    "毒品", "鸦片", "吗啡", "大麻", "香烟", "威士忌", "酗酒", "醉", "自杀",
]

# Words worth teaching that ECDICT's top-frequency cut may miss.  Their ECDICT row
# (if any) supplies phonetics and inflection forms; the meaning override below makes
# them child appropriate.
KID_WORDS = {
    "mom", "mommy", "mum", "mummy", "dad", "daddy", "granny", "grandma", "grandpa",
    "grandad", "granddad", "teddy", "snowman", "unicorn", "mermaid", "fairy",
    "dragon", "dinosaur", "superhero", "cartoon", "episode", "telly", "cross",
    "poorly", "tummy", "potty", "dummy", "nappy", "pram", "pushchair", "wellies",
    "trainers", "jumper", "pyjamas", "biscuit", "biscuits", "crisps", "chips",
    "sweets", "candy", "cookie", "lolly", "lollipop", "playground", "nursery",
    "cinema", "film", "football", "swimming", "picnic", "rainbow", "puddle",
    "muddy", "yummy", "yucky", "naughty", "cheeky", "grumpy", "brilliant",
    "paddling", "sandpit", "seesaw", "trampoline", "kite", "puppy", "kitten",
    "bunny", "kitty", "duckling", "chick", "piglet", "pony", "lamb", "cub",
    "tummy", "blankie", "brolly", "suncream", "firetruck", "firefighter", "ambulance",
    "police", "tractor", "excavator", "rocket", "spaceship", "submarine",
    "scooter", "bicycle", "helicopter", "zebra", "giraffe", "hippo", "rhino",
    "panda", "koala", "penguin", "dolphin", "shark", "whale", "octopus", "crab",
    "turtle", "snail", "butterfly", "ladybug", "squirrel", "hedgehog", "owl",
    "parrot", "peacock", "rooster", "goose", "swan", "kangaroo", "chocolate",
    "pancake", "popcorn", "sandwich", "noodle", "noodles", "broccoli", "carrot",
    "tomato", "potato", "cheese", "butter", "juice", "watermelon", "strawberry",
    "cherry", "lemon", "peach", "mango", "pineapple", "coconut", "avocado",
    "blanket", "pillow", "bathtub", "toothbrush", "toothpaste", "backpack",
    "lunchbox", "crayon", "scissors", "glue", "marker", "pencil", "ruler",
    "doctor", "nurse", "farmer", "driver", "pilot", "singer", "dancer", "painter",
    "dentist", "chef", "vet", "prince", "princess", "king", "queen", "knight",
    "pirate", "wizard", "witch", "ghost", "monster", "robot", "doll", "balloon",
    "bubble", "puzzle", "swing", "slide", "thunder", "lightning", "snowflake",
    "sunny", "cloudy", "rainy", "snowy", "windy", "stormy", "cozy", "snug",
    "brilliant", "fantastic", "favourite", "favorite", "exciting", "surprised",
    "proud", "lonely", "worried", "shy", "friendly", "helpful", "polite",
    "quiet", "noisy", "careful", "dangerous", "safe", "secret", "magic",
    "treasure", "adventure", "holiday", "weekend", "birthday", "party", "present",
    "gift", "invitation", "balloon", "costume", "crown", "cape", "mask",
}

# Common contractions are high-value function words in animation dialogue.
KID_WORDS.update({
    "don't", "doesn't", "didn't", "can't", "couldn't", "won't", "wouldn't",
    "isn't", "aren't", "wasn't", "weren't", "haven't", "hasn't", "hadn't",
    "i'm", "i'll", "i've", "i'd", "it's", "that's", "what's", "let's",
    "we'll", "they'll", "you'll", "we've", "they've", "you'd", "he'd",
    "she'd", "we'd", "they'd", "there's", "here's",
})

# Hand-curated meanings for words where the first ECDICT sense is misleading or
# adult-oriented.  "pos|meaning" is stored exactly as shown in the word card.
OVERRIDES: dict[str, tuple[str | None, str]] = {
    "a": ("art.", "一个"),
    "an": ("art.", "一个"),
    "the": ("art.", "这；那"),
    "i": ("pron.", "我"),
    "blue": ("adj.", "蓝色的；蓝色"),
    "orange": ("n.", "橙子；橙色"),
    "purple": ("adj.", "紫色的；紫色"),
    "pink": ("adj.", "粉色的；粉色"),
    "green": ("adj.", "绿色的；绿色"),
    "red": ("adj.", "红色的；红色"),
    "yellow": ("adj.", "黄色的；黄色"),
    "brown": ("adj.", "棕色的；棕色"),
    "black": ("adj.", "黑色的；黑色"),
    "white": ("adj.", "白色的；白色"),
    "grey": ("adj.", "灰色的；灰色"),
    "gray": ("adj.", "灰色的；灰色"),
    "mum": ("n.", "妈妈"),
    "mummy": ("n.", "妈妈；木乃伊"),
    "mom": ("n.", "妈妈"),
    "mommy": ("n.", "妈妈"),
    "dad": ("n.", "爸爸"),
    "daddy": ("n.", "爸爸"),
    "granny": ("n.", "奶奶；外婆"),
    "grandma": ("n.", "奶奶；外婆"),
    "grandpa": ("n.", "爷爷；外公"),
    "grandad": ("n.", "爷爷；外公"),
    "granddad": ("n.", "爷爷；外公"),
    "teddy": ("n.", "泰迪熊"),
    "snowman": ("n.", "雪人"),
    "unicorn": ("n.", "独角兽"),
    "mermaid": ("n.", "美人鱼"),
    "fairy": ("n.", "小仙女；仙子"),
    "dragon": ("n.", "龙"),
    "dinosaur": ("n.", "恐龙"),
    "superhero": ("n.", "超级英雄"),
    "cartoon": ("n.", "动画片"),
    "episode": ("n.", "一集"),
    "telly": ("n.", "电视"),
    "cross": ("adj.", "生气的"),
    "poorly": ("adj.", "不舒服的；生病的"),
    "tummy": ("n.", "肚子"),
    "potty": ("n.", "便盆"),
    "dummy": ("n.", "安抚奶嘴"),
    "nappy": ("n.", "尿布"),
    "pram": ("n.", "婴儿推车"),
    "pushchair": ("n.", "婴儿推车"),
    "wellies": ("n.", "雨靴"),
    "trainers": ("n.", "运动鞋"),
    "jumper": ("n.", "套头衫"),
    "pyjamas": ("n.", "睡衣"),
    "biscuit": ("n.", "饼干"),
    "biscuits": ("n.", "饼干"),
    "crisps": ("n.", "薯片"),
    "chips": ("n.", "薯条"),
    "sweets": ("n.", "糖果"),
    "candy": ("n.", "糖果"),
    "cookie": ("n.", "饼干"),
    "lolly": ("n.", "冰棍"),
    "lollipop": ("n.", "棒棒糖"),
    "playground": ("n.", "操场；游乐场"),
    "nursery": ("n.", "幼儿园"),
    "cinema": ("n.", "电影院"),
    "film": ("n.", "电影"),
    "football": ("n.", "足球"),
    "swimming": ("n.", "游泳"),
    "picnic": ("n.", "野餐"),
    "rainbow": ("n.", "彩虹"),
    "puddle": ("n.", "水坑"),
    "muddy": ("adj.", "泥泞的"),
    "yummy": ("adj.", "好吃的"),
    "yucky": ("adj.", "难吃的；恶心的"),
    "naughty": ("adj.", "淘气的"),
    "cheeky": ("adj.", "调皮的"),
    "grumpy": ("adj.", "脾气不好的"),
    "brilliant": ("adj.", "很棒的"),
    "cat": ("n.", "猫"),
    "dog": ("n.", "狗"),
    "puppy": ("n.", "小狗"),
    "kitty": ("n.", "小猫"),
    "kitten": ("n.", "小猫"),
    "bunny": ("n.", "小兔子"),
    "duckling": ("n.", "小鸭子"),
    "chick": ("n.", "小鸡"),
    "piglet": ("n.", "小猪"),
    "pony": ("n.", "小马"),
    "lamb": ("n.", "小羊"),
    "cub": ("n.", "幼崽"),
    "monkey": ("n.", "猴子"),
    "elephant": ("n.", "大象"),
    "giraffe": ("n.", "长颈鹿"),
    "hippo": ("n.", "河马"),
    "rhino": ("n.", "犀牛"),
    "zebra": ("n.", "斑马"),
    "panda": ("n.", "熊猫"),
    "koala": ("n.", "考拉"),
    "penguin": ("n.", "企鹅"),
    "dolphin": ("n.", "海豚"),
    "shark": ("n.", "鲨鱼"),
    "whale": ("n.", "鲸鱼"),
    "octopus": ("n.", "章鱼"),
    "crab": ("n.", "螃蟹"),
    "turtle": ("n.", "乌龟"),
    "snail": ("n.", "蜗牛"),
    "butterfly": ("n.", "蝴蝶"),
    "ladybug": ("n.", "瓢虫"),
    "squirrel": ("n.", "松鼠"),
    "hedgehog": ("n.", "刺猬"),
    "owl": ("n.", "猫头鹰"),
    "parrot": ("n.", "鹦鹉"),
    "peacock": ("n.", "孔雀"),
    "rooster": ("n.", "公鸡"),
    "goose": ("n.", "鹅"),
    "swan": ("n.", "天鹅"),
    "kangaroo": ("n.", "袋鼠"),
    "chocolate": ("n.", "巧克力"),
    "pancake": ("n.", "煎饼；薄饼"),
    "popcorn": ("n.", "爆米花"),
    "sandwich": ("n.", "三明治"),
    "noodle": ("n.", "面条"),
    "noodles": ("n.", "面条"),
    "broccoli": ("n.", "西兰花"),
    "carrot": ("n.", "胡萝卜"),
    "tomato": ("n.", "西红柿"),
    "potato": ("n.", "土豆"),
    "cheese": ("n.", "奶酪"),
    "butter": ("n.", "黄油"),
    "juice": ("n.", "果汁"),
    "apple": ("n.", "苹果"),
    "banana": ("n.", "香蕉"),
    "watermelon": ("n.", "西瓜"),
    "strawberry": ("n.", "草莓"),
    "cherry": ("n.", "樱桃"),
    "lemon": ("n.", "柠檬"),
    "peach": ("n.", "桃子"),
    "mango": ("n.", "芒果"),
    "pineapple": ("n.", "菠萝"),
    "coconut": ("n.", "椰子"),
    "avocado": ("n.", "牛油果"),
    "blanket": ("n.", "毯子"),
    "pillow": ("n.", "枕头"),
    "bathtub": ("n.", "浴缸"),
    "toothbrush": ("n.", "牙刷"),
    "toothpaste": ("n.", "牙膏"),
    "backpack": ("n.", "双肩背包"),
    "lunchbox": ("n.", "午餐盒"),
    "crayon": ("n.", "蜡笔"),
    "scissors": ("n.", "剪刀"),
    "glue": ("n.", "胶水"),
    "marker": ("n.", "记号笔"),
    "pencil": ("n.", "铅笔"),
    "ruler": ("n.", "尺子"),
    "doctor": ("n.", "医生"),
    "nurse": ("n.", "护士"),
    "farmer": ("n.", "农民"),
    "driver": ("n.", "司机"),
    "pilot": ("n.", "飞行员"),
    "singer": ("n.", "歌手"),
    "dancer": ("n.", "舞者"),
    "painter": ("n.", "画家"),
    "dentist": ("n.", "牙医"),
    "chef": ("n.", "厨师"),
    "vet": ("n.", "兽医"),
    "prince": ("n.", "王子"),
    "princess": ("n.", "公主"),
    "king": ("n.", "国王"),
    "queen": ("n.", "女王；王后"),
    "knight": ("n.", "骑士"),
    "pirate": ("n.", "海盗"),
    "wizard": ("n.", "巫师"),
    "witch": ("n.", "女巫"),
    "ghost": ("n.", "幽灵"),
    "monster": ("n.", "怪物"),
    "robot": ("n.", "机器人"),
    "doll": ("n.", "玩偶"),
    "balloon": ("n.", "气球"),
    "bubble": ("n.", "泡泡"),
    "puzzle": ("n.", "拼图；谜题"),
    "swing": ("n.", "秋千；摆动"),
    "slide": ("n.", "滑梯；滑动"),
    "thunder": ("n.", "雷声"),
    "lightning": ("n.", "闪电"),
    "snow": ("n.", "雪"),
    "rain": ("n.", "雨"),
    "wind": ("n.", "风"),
    "sunny": ("adj.", "晴朗的"),
    "cloudy": ("adj.", "多云的"),
    "rainy": ("adj.", "下雨的"),
    "snowy": ("adj.", "下雪的"),
    "windy": ("adj.", "有风的"),
    "storm": ("n.", "暴风雨"),
    "stormy": ("adj.", "暴风雨般的"),
    "cozy": ("adj.", "温暖舒适的"),
    "snug": ("adj.", "温暖舒适的"),
    "fantastic": ("adj.", "极好的"),
    "favourite": ("adj.", "最喜欢的"),
    "favorite": ("adj.", "最喜欢的"),
    "exciting": ("adj.", "令人兴奋的"),
    "surprised": ("adj.", "感到惊讶的"),
    "proud": ("adj.", "自豪的"),
    "lonely": ("adj.", "孤独的"),
    "worried": ("adj.", "担心的"),
    "shy": ("adj.", "害羞的"),
    "friendly": ("adj.", "友好的"),
    "helpful": ("adj.", "有帮助的"),
    "polite": ("adj.", "有礼貌的"),
    "quiet": ("adj.", "安静的"),
    "noisy": ("adj.", "吵闹的"),
    "careful": ("adj.", "小心的"),
    "dangerous": ("adj.", "危险的"),
    "safe": ("adj.", "安全的"),
    "secret": ("n.", "秘密"),
    "magic": ("n.", "魔法"),
    "treasure": ("n.", "宝藏"),
    "adventure": ("n.", "冒险"),
    "holiday": ("n.", "假期"),
    "weekend": ("n.", "周末"),
    "birthday": ("n.", "生日"),
    "party": ("n.", "聚会；派对"),
    "present": ("n.", "礼物"),
    "gift": ("n.", "礼物"),
    "invitation": ("n.", "邀请；请柬"),
    "costume": ("n.", "服装；戏服"),
    "crown": ("n.", "王冠"),
    "cape": ("n.", "披风"),
    "mask": ("n.", "面具"),
    "sun": ("n.", "太阳"),
    "moon": ("n.", "月亮"),
    "star": ("n.", "星星"),
    "sky": ("n.", "天空"),
    "tree": ("n.", "树"),
    "flower": ("n.", "花"),
    "grass": ("n.", "草"),
    "leaf": ("n.", "叶子"),
    "river": ("n.", "河流"),
    "lake": ("n.", "湖"),
    "sea": ("n.", "大海"),
    "ocean": ("n.", "海洋"),
    "mountain": ("n.", "山"),
    "hill": ("n.", "小山"),
    "forest": ("n.", "森林"),
    "beach": ("n.", "海滩"),
    "island": ("n.", "岛屿"),
    "garden": ("n.", "花园"),
    "park": ("n.", "公园"),
    "farm": ("n.", "农场"),
    "zoo": ("n.", "动物园"),
    "library": ("n.", "图书馆"),
    "museum": ("n.", "博物馆"),
    "hospital": ("n.", "医院"),
    "shop": ("n.", "商店"),
    "store": ("n.", "商店"),
    "market": ("n.", "市场"),
    "restaurant": ("n.", "饭店"),
    "school": ("n.", "学校"),
    "classroom": ("n.", "教室"),
    "homework": ("n.", "家庭作业"),
    "book": ("n.", "书"),
    "house": ("n.", "房子"),
    "room": ("n.", "房间"),
    "kitchen": ("n.", "厨房"),
    "bathroom": ("n.", "浴室"),
    "bedroom": ("n.", "卧室"),
    "sofa": ("n.", "沙发"),
    "lamp": ("n.", "台灯"),
    "clock": ("n.", "时钟"),
    "phone": ("n.", "电话；手机"),
    "camera": ("n.", "相机"),
    "computer": ("n.", "电脑"),
    "television": ("n.", "电视"),
    "radio": ("n.", "收音机"),
    "umbrella": ("n.", "雨伞"),
    "hat": ("n.", "帽子"),
    "shoe": ("n.", "鞋"),
    "sock": ("n.", "袜子"),
    "coat": ("n.", "外套"),
    "jacket": ("n.", "夹克衫"),
    "dress": ("n.", "连衣裙"),
    "shirt": ("n.", "衬衫"),
    "pants": ("n.", "裤子"),
    "skirt": ("n.", "裙子"),
    "glove": ("n.", "手套"),
    "scarf": ("n.", "围巾"),
    "glasses": ("n.", "眼镜"),
    "bag": ("n.", "包"),
    "basket": ("n.", "篮子"),
    "car": ("n.", "汽车"),
    "bus": ("n.", "公交车"),
    "truck": ("n.", "卡车"),
    "train": ("n.", "火车"),
    "plane": ("n.", "飞机"),
    "boat": ("n.", "小船"),
    "ship": ("n.", "大船"),
    "bike": ("n.", "自行车"),
    "bicycle": ("n.", "自行车"),
    "taxi": ("n.", "出租车"),
    "rocket": ("n.", "火箭"),
    "helicopter": ("n.", "直升机"),
    "ambulance": ("n.", "救护车"),
    "firetruck": ("n.", "消防车"),
    "tractor": ("n.", "拖拉机"),
    "excavator": ("n.", "挖掘机"),
    "spaceship": ("n.", "宇宙飞船"),
    "submarine": ("n.", "潜水艇"),
    "scooter": ("n.", "滑板车"),
    "head": ("n.", "头"),
    "hair": ("n.", "头发"),
    "face": ("n.", "脸"),
    "eye": ("n.", "眼睛"),
    "ear": ("n.", "耳朵"),
    "nose": ("n.", "鼻子"),
    "mouth": ("n.", "嘴巴"),
    "tooth": ("n.", "牙齿"),
    "teeth": ("n.", "牙齿"),
    "tongue": ("n.", "舌头"),
    "neck": ("n.", "脖子"),
    "arm": ("n.", "手臂"),
    "hand": ("n.", "手"),
    "finger": ("n.", "手指"),
    "thumb": ("n.", "大拇指"),
    "leg": ("n.", "腿"),
    "foot": ("n.", "脚"),
    "feet": ("n.", "脚"),
    "knee": ("n.", "膝盖"),
    "toe": ("n.", "脚趾"),
    "shoulder": ("n.", "肩膀"),
    "back": ("n.", "背；后面"),
    "stomach": ("n.", "胃；肚子"),
    "heart": ("n.", "心"),
    "morning": ("n.", "早晨"),
    "afternoon": ("n.", "下午"),
    "evening": ("n.", "傍晚"),
    "night": ("n.", "夜晚"),
    "day": ("n.", "天；白天"),
    "week": ("n.", "星期"),
    "month": ("n.", "月"),
    "year": ("n.", "年"),
    "today": ("adv.", "今天"),
    "tomorrow": ("adv.", "明天"),
    "yesterday": ("adv.", "昨天"),
    "summer": ("n.", "夏天"),
    "winter": ("n.", "冬天"),
    "spring": ("n.", "春天"),
    "autumn": ("n.", "秋天"),
    "fall": ("n.", "秋天；落下"),
    "hello": ("int.", "你好"),
    "hi": ("int.", "你好"),
    "bye": ("int.", "再见"),
    "goodbye": ("int.", "再见"),
    "goodnight": ("int.", "晚安"),
    "please": ("adv.", "请"),
    "thanks": ("int.", "谢谢"),
    "thank": ("v.", "感谢"),
    "sorry": ("adj.", "对不起的；难过的"),
    "welcome": ("int.", "欢迎"),
    "yay": ("int.", "耶！"),
    "wow": ("int.", "哇！"),
    "hooray": ("int.", "好耶！"),
    "oops": ("int.", "哎呀！"),
    "okay": ("adj.", "好的"),
    "ok": ("adj.", "好的"),
    "yes": ("int.", "是的"),
    "no": ("int.", "不"),
    "eat": ("v.", "吃"),
    "drink": ("v.", "喝"),
    "sleep": ("v.", "睡觉"),
    "wake": ("v.", "醒来"),
    "wash": ("v.", "洗"),
    "brush": ("v.", "刷"),
    "clean": ("v.", "打扫；清洁"),
    "cook": ("v.", "做饭"),
    "bake": ("v.", "烘烤"),
    "draw": ("v.", "画画"),
    "paint": ("v.", "涂色；绘画"),
    "read": ("v.", "读"),
    "write": ("v.", "写"),
    "listen": ("v.", "听"),
    "watch": ("v.", "看；观看"),
    "play": ("v.", "玩；播放"),
    "laugh": ("v.", "笑"),
    "cry": ("v.", "哭"),
    "smile": ("v.", "微笑"),
    "hug": ("v.", "拥抱"),
    "kiss": ("v.", "亲吻"),
    "wave": ("v.", "挥手"),
    "clap": ("v.", "拍手"),
    "point": ("v.", "指"),
    "sit": ("v.", "坐"),
    "stand": ("v.", "站"),
    "fall": ("v.", "落下；跌倒"),
    "catch": ("v.", "接住"),
    "throw": ("v.", "扔"),
    "push": ("v.", "推"),
    "pull": ("v.", "拉"),
    "open": ("v.", "打开"),
    "close": ("v.", "关上"),
    "help": ("v.", "帮助"),
    "share": ("v.", "分享"),
    "give": ("v.", "给"),
    "take": ("v.", "拿；带走"),
    "make": ("v.", "制作"),
    "build": ("v.", "建造"),
    "fix": ("v.", "修理"),
    "look": ("v.", "看"),
    "see": ("v.", "看见"),
    "hear": ("v.", "听见"),
    "smell": ("v.", "闻"),
    "taste": ("v.", "尝"),
    "think": ("v.", "想"),
    "know": ("v.", "知道"),
    "find": ("v.", "找到"),
    "hide": ("v.", "躲藏"),
    "seek": ("v.", "寻找"),
    "wait": ("v.", "等待"),
    "come": ("v.", "来"),
    "go": ("v.", "去"),
    "stop": ("v.", "停止"),
    "start": ("v.", "开始"),
    "turn": ("v.", "转动；转弯"),
    "try": ("v.", "尝试"),
    "ask": ("v.", "问"),
    "answer": ("v.", "回答"),
    "call": ("v.", "叫；打电话"),
    "talk": ("v.", "交谈"),
    "say": ("v.", "说"),
    "tell": ("v.", "告诉"),
    "shout": ("v.", "喊叫"),
    "whisper": ("v.", "小声说"),
    "walk": ("v.", "走路"),
    "jump": ("v.", "跳"),
    "hop": ("v.", "单脚跳"),
    "skip": ("v.", "蹦蹦跳跳；跳绳"),
    "dance": ("v.", "跳舞"),
    "sing": ("v.", "唱歌"),
    "swim": ("v.", "游泳"),
    "fly": ("v.", "飞"),
    "climb": ("v.", "爬"),
    "crawl": ("v.", "爬行"),
    "ride": ("v.", "骑"),
    "drive": ("v.", "驾驶"),
    "run": ("v.", "跑"),
    "happy": ("adj.", "开心的"),
    "sad": ("adj.", "难过的"),
    "angry": ("adj.", "生气的"),
    "scared": ("adj.", "害怕的"),
    "afraid": ("adj.", "害怕的"),
    "excited": ("adj.", "兴奋的"),
    "tired": ("adj.", "累的"),
    "sleepy": ("adj.", "困的"),
    "hungry": ("adj.", "饿的"),
    "thirsty": ("adj.", "渴的"),
    "sick": ("adj.", "生病的"),
    "ill": ("adj.", "生病的"),
    "better": ("adj.", "更好的"),
    "brave": ("adj.", "勇敢的"),
    "kind": ("adj.", "友善的；善良的"),
    "nice": ("adj.", "友好的；好的"),
    "funny": ("adj.", "有趣的；滑稽的"),
    "silly": ("adj.", "傻乎乎的"),
    "clever": ("adj.", "聪明的"),
    "lovely": ("adj.", "可爱的；美好的"),
    "cute": ("adj.", "可爱的"),
    "beautiful": ("adj.", "美丽的"),
    "pretty": ("adj.", "漂亮的"),
    "great": ("adj.", "很棒的"),
    "super": ("adj.", "超级的"),
    "big": ("adj.", "大的"),
    "small": ("adj.", "小的"),
    "little": ("adj.", "小的；少量的"),
    "huge": ("adj.", "巨大的"),
    "tiny": ("adj.", "很小的"),
    "fat": ("adj.", "胖的"),
    "thin": ("adj.", "瘦的"),
    "tall": ("adj.", "高的"),
    "short": ("adj.", "矮的；短的"),
    "long": ("adj.", "长的"),
    "fast": ("adj.", "快的"),
    "slow": ("adj.", "慢的"),
    "loud": ("adj.", "大声的"),
    "wet": ("adj.", "湿的"),
    "dry": ("adj.", "干的"),
    "dirty": ("adj.", "脏的"),
    "ready": ("adj.", "准备好的"),
    "busy": ("adj.", "忙的"),
    "free": ("adj.", "空闲的；免费的"),
    "full": ("adj.", "满的；饱的"),
    "empty": ("adj.", "空的"),
    "closed": ("adj.", "关着的"),
    "lost": ("adj.", "迷路的；丢失的"),
    "broken": ("adj.", "坏了的"),
    "special": ("adj.", "特别的"),
    "different": ("adj.", "不同的"),
    "same": ("adj.", "相同的"),
    "next": ("adj.", "下一个的"),
    "last": ("adj.", "最后的"),
    "first": ("adj.", "第一的"),
    "second": ("adj.", "第二的"),
    "third": ("adj.", "第三的"),
    "again": ("adv.", "再一次"),
    "maybe": ("adv.", "也许"),
    "together": ("adv.", "一起"),
    "outside": ("adv.", "在外面"),
    "inside": ("adv.", "在里面"),
    "upstairs": ("adv.", "在楼上"),
    "downstairs": ("adv.", "在楼下"),
    "away": ("adv.", "离开；远去"),
    "here": ("adv.", "这里"),
    "there": ("adv.", "那里"),
    "everywhere": ("adv.", "到处"),
    "somewhere": ("adv.", "某处"),
    "nowhere": ("adv.", "无处"),
}

OVERRIDES.update({
    "don't": (None, "不要；不"),
    "doesn't": (None, "不（第三人称单数）"),
    "didn't": (None, "没有（过去式）"),
    "can't": (None, "不能"),
    "couldn't": (None, "不能（过去式）"),
    "won't": (None, "不会"),
    "wouldn't": (None, "不会"),
    "isn't": (None, "不是"),
    "aren't": (None, "不是"),
    "wasn't": (None, "不是（过去式）"),
    "weren't": (None, "不是（过去式）"),
    "haven't": (None, "还没有"),
    "hasn't": (None, "还没有"),
    "hadn't": (None, "还没有（过去式）"),
    "i'm": (None, "我是"),
    "i'll": (None, "我会"),
    "i've": (None, "我已经"),
    "i'd": (None, "我会；我想"),
    "it's": (None, "它是；它是"),
    "that's": (None, "那是"),
    "what's": (None, "是什么"),
    "let's": (None, "让我们"),
    "we'll": (None, "我们会"),
    "they'll": (None, "他们会"),
    "you'll": (None, "你会"),
    "we've": (None, "我们已经"),
    "they've": (None, "他们已经"),
    "you'd": (None, "你会；你想"),
    "he'd": (None, "他会；他想"),
    "she'd": (None, "她会；她想"),
    "we'd": (None, "我们会；我们想"),
    "they'd": (None, "他们会；他们想"),
    "there's": (None, "有"),
    "here's": (None, "这是"),
})

# Extra teaching entries that may not exist in ECDICT at all.  (text-only if phonetic is None)
EXTRA_ENTRIES: dict[str, tuple[str | None, str, str | None, int, str | None]] = {
    "icecream": (None, "冰淇淋", "🍦", 1, "n."),
    "telly": ("'teli", "电视", "📺", 1, "n."),
    "wellies": (None, "雨靴", "🥾", 1, "n."),
    "pyjamas": (None, "睡衣", "🛏️", 1, "n."),
    "teddy": ("'tedi", "泰迪熊", "🧸", 1, "n."),
    "snowman": ("'snəʊmæn", "雪人", "⛄", 1, "n."),
    "superhero": (None, "超级英雄", "🦸", 2, "n."),
    "cartoon": (None, "动画片", "📺", 2, "n."),
    "episode": (None, "一集", "📺", 2, "n."),
    "firetruck": (None, "消防车", "🚒", 1, "n."),
    "playground": (None, "操场；游乐场", "🛝", 1, "n."),
    "lunchbox": (None, "午餐盒", "🍱", 1, "n."),
    "blankie": (None, "小毯子", "🛏️", 1, "n."),
    "brolly": (None, "雨伞", "☂️", 1, "n."),
    "suncream": (None, "防晒霜", "🧴", 2, "n."),
    "paddling": (None, "戏水", "🏊", 1, "n."),
    "sandpit": (None, "沙坑", "🏖️", 1, "n."),
    "seesaw": (None, "跷跷板", "🛝", 1, "n."),
    "trampoline": (None, "蹦床", "🤸", 1, "n."),
    "bubble": (None, "泡泡", "🫧", 1, "n."),
    "lolly": (None, "冰棍", "🍭", 1, "n."),
    "lollipop": (None, "棒棒糖", "🍭", 1, "n."),
    "yucky": (None, "难吃的；恶心的", "🤢", 1, "adj."),
    "yummy": (None, "好吃的", "😋", 1, "adj."),
    "cozy": (None, "温暖舒适的", "🛋️", 2, "adj."),
    "snug": (None, "温暖舒适的", "🛋️", 2, "adj."),
    "cheeky": (None, "调皮的", "😜", 2, "adj."),
    "grumpy": (None, "脾气不好的", "😠", 2, "adj."),
    "brilliant": (None, "很棒的", "✨", 2, "adj."),
    "muddy": (None, "泥泞的", "🥾", 1, "adj."),
    "puddle": (None, "水坑", "💧", 1, "n."),
    "teddybear": (None, "泰迪熊", "🧸", 1, "n."),
    "tummy": (None, "肚子", "🫃", 1, "n."),
    "potty": (None, "便盆", "🚽", 1, "n."),
    "nappy": (None, "尿布", "🧷", 1, "n."),
    "pram": (None, "婴儿推车", "👶", 1, "n."),
    "pushchair": (None, "婴儿推车", "👶", 1, "n."),
    "cross": (None, "生气的", "😠", 1, "adj."),
    "poorly": (None, "不舒服的；生病的", "🤒", 1, "adj."),
    "mermaid": (None, "美人鱼", "🧜‍♀️", 2, "n."),
    "fairy": (None, "小仙女；仙子", "🧚", 2, "n."),
    "unicorn": (None, "独角兽", "🦄", 2, "n."),
    "dinosaur": (None, "恐龙", "🦕", 1, "n."),
    "dragon": (None, "龙", "🐉", 1, "n."),
    "ghost": (None, "幽灵", "👻", 1, "n."),
    "wizard": (None, "巫师", "🧙", 2, "n."),
    "witch": (None, "女巫", "🧙‍♀️", 2, "n."),
    "pirate": (None, "海盗", "🏴‍☠️", 2, "n."),
    "knight": (None, "骑士", "🤺", 2, "n."),
    "princess": (None, "公主", "👸", 1, "n."),
    "prince": (None, "王子", "🤴", 1, "n."),
    "queen": (None, "女王；王后", "👑", 1, "n."),
    "king": (None, "国王", "🤴", 1, "n."),
    "crown": (None, "王冠", "👑", 1, "n."),
    "cape": (None, "披风", "🦸", 2, "n."),
    "mask": (None, "面具", "🎭", 2, "n."),
    "present": (None, "礼物", "🎁", 1, "n."),
    "gift": (None, "礼物", "🎁", 1, "n."),
    "invitation": (None, "邀请；请柬", "💌", 2, "n."),
    "costume": (None, "服装；戏服", "👗", 2, "n."),
    "adventure": (None, "冒险", "🗺️", 2, "n."),
    "treasure": (None, "宝藏", "💰", 2, "n."),
    "secret": (None, "秘密", "🤫", 2, "n."),
    "magic": (None, "魔法", "✨", 2, "n."),
}

# word -> emoji.  Used for the picture card in the word sheet.  Not every entry has one;
# the UI falls back to a styled tile with the first letter.
EMOJI = {
    # animals
    "cat": "🐱", "dog": "🐶", "puppy": "🐶", "kitty": "🐱", "kitten": "🐱",
    "bird": "🐦", "fish": "🐟", "duck": "🦆", "duckling": "🦆", "frog": "🐸",
    "pig": "🐷", "piglet": "🐷", "cow": "🐮", "sheep": "🐑", "lamb": "🐑",
    "horse": "🐴", "pony": "🐴", "chicken": "🐔", "chick": "🐤", "rabbit": "🐰",
    "bunny": "🐰", "mouse": "🐭", "bear": "🐻", "lion": "🦁", "tiger": "🐯",
    "elephant": "🐘", "monkey": "🐵", "giraffe": "🦒", "zebra": "🦓",
    "panda": "🐼", "koala": "🐨", "kangaroo": "🦘", "penguin": "🐧",
    "dolphin": "🐬", "whale": "🐳", "shark": "🦈", "octopus": "🐙",
    "crab": "🦀", "turtle": "🐢", "snail": "🐌", "butterfly": "🦋",
    "bee": "🐝", "ant": "🐜", "spider": "🕷️", "ladybug": "🐞",
    "dinosaur": "🦕", "dragon": "🐉", "unicorn": "🦄", "fox": "🦊",
    "wolf": "🐺", "deer": "🦌", "squirrel": "🐿️", "hedgehog": "🦔",
    "bat": "🦇", "owl": "🦉", "parrot": "🦜", "peacock": "🦚",
    "rooster": "🐓", "goose": "🪿", "swan": "🦢", "seal": "🦭",
    "hippo": "🦛", "rhino": "🦏", "crocodile": "🐊", "camel": "🐫",
    # food
    "apple": "🍎", "banana": "🍌", "orange": "🍊", "pear": "🍐", "grape": "🍇",
    "watermelon": "🍉", "strawberry": "🍓", "cherry": "🍒", "lemon": "🍋",
    "peach": "🍑", "mango": "🥭", "pineapple": "🍍", "coconut": "🥥",
    "avocado": "🥑", "egg": "🥚", "bread": "🍞", "cheese": "🧀", "butter": "🧈",
    "milk": "🥛", "juice": "🧃", "water": "💧", "tea": "🍵", "cake": "🍰",
    "cookie": "🍪", "biscuit": "🍪", "pancake": "🥞", "popcorn": "🍿",
    "sandwich": "🥪", "noodle": "🍜", "noodles": "🍜", "pizza": "🍕",
    "chocolate": "🍫", "candy": "🍬", "sweets": "🍬", "lollipop": "🍭",
    "lolly": "🍭", "icecream": "🍦", "carrot": "🥕", "tomato": "🍅",
    "potato": "🥔", "broccoli": "🥦", "banana": "🍌", "breakfast": "🍳",
    "lunch": "🍱", "dinner": "🍽️", "snack": "🍿", "honey": "🍯",
    # family / people
    "mum": "👩", "mummy": "👩", "mom": "👩", "mommy": "👩", "dad": "👨",
    "daddy": "👨", "granny": "👵", "grandma": "👵", "grandpa": "👴",
    "grandad": "👴", "granddad": "👴", "baby": "👶", "boy": "👦", "girl": "👧",
    "man": "👨", "woman": "👩", "friend": "🧑‍🤝‍🧑", "family": "👨‍👩‍👧",
    "teacher": "👩‍🏫", "doctor": "👩‍⚕️", "nurse": "👩‍⚕️", "farmer": "👨‍🌾",
    "driver": "🚗", "pilot": "👩‍✈️", "singer": "🎤", "dancer": "💃",
    "painter": "🎨", "dentist": "🦷", "chef": "👨‍🍳", "vet": "🐾",
    "prince": "🤴", "princess": "👸", "king": "🤴", "queen": "👑",
    "knight": "🤺", "pirate": "🏴‍☠️", "wizard": "🧙", "witch": "🧙‍♀️",
    "ghost": "👻", "monster": "👹", "fairy": "🧚", "mermaid": "🧜‍♀️",
    "superhero": "🦸",
    # body
    "head": "🧠", "hair": "💇", "face": "🙂", "eye": "👁️", "ear": "👂",
    "nose": "👃", "mouth": "👄", "tooth": "🦷", "teeth": "🦷",
    "tongue": "👅", "neck": "🧣", "arm": "💪", "hand": "✋",
    "finger": "👆", "thumb": "👍", "leg": "🦵", "foot": "🦶",
    "feet": "🦶", "knee": "🦵", "toe": "🦶", "shoulder": "💪",
    "back": "🔙", "stomach": "🫃", "tummy": "🫃", "heart": "❤️",
    # nature / weather
    "sun": "☀️", "moon": "🌙", "star": "⭐", "sky": "🌤️", "tree": "🌳",
    "flower": "🌸", "grass": "🌿", "leaf": "🍃", "river": "🏞️", "lake": "🏞️",
    "sea": "🌊", "ocean": "🌊", "mountain": "⛰️", "hill": "⛰️",
    "forest": "🌲", "beach": "🏖️", "island": "🏝️", "garden": "🌷",
    "park": "🏞️", "farm": "🚜", "zoo": "🦁", "rainbow": "🌈",
    "rain": "🌧️", "snow": "❄️", "wind": "🌬️", "cloud": "☁️",
    "sunny": "☀️", "cloudy": "☁️", "rainy": "🌧️", "snowy": "❄️",
    "windy": "🌬️", "storm": "⛈️", "stormy": "⛈️", "thunder": "⚡",
    "lightning": "⚡", "snowflake": "❄️", "puddle": "💧", "muddy": "🥾",
    "fire": "🔥", "water": "💧", "ice": "🧊", "earth": "🌍", "world": "🌍",
    # places / objects
    "house": "🏠", "home": "🏠", "room": "🚪", "kitchen": "🍳",
    "bathroom": "🛁", "bedroom": "🛏️", "sofa": "🛋️", "bed": "🛏️",
    "lamp": "💡", "clock": "🕰️", "phone": "📱", "camera": "📷",
    "computer": "💻", "television": "📺", "radio": "📻", "umbrella": "☂️",
    "hat": "🎩", "shoe": "👟", "sock": "🧦", "coat": "🧥", "jacket": "🧥",
    "dress": "👗", "shirt": "👕", "pants": "👖", "skirt": "👗",
    "glove": "🧤", "scarf": "🧣", "glasses": "👓", "bag": "👜",
    "basket": "🧺", "book": "📚", "school": "🏫", "classroom": "🏫",
    "library": "📚", "museum": "🏛️", "hospital": "🏥", "shop": "🛍️",
    "store": "🏪", "market": "🛒", "restaurant": "🍽️", "playground": "🛝",
    "car": "🚗", "bus": "🚌", "truck": "🚚", "train": "🚆", "plane": "✈️",
    "boat": "⛵", "ship": "🚢", "bike": "🚲", "bicycle": "🚲", "taxi": "🚕",
    "rocket": "🚀", "helicopter": "🚁", "ambulance": "🚑", "firetruck": "🚒",
    "tractor": "🚜", "excavator": "🚜", "spaceship": "🛸", "submarine": "🚢",
    "scooter": "🛴", "balloon": "🎈", "bubble": "🫧", "kite": "🪁",
    "ball": "⚽", "doll": "🪆", "robot": "🤖", "teddy": "🧸", "puzzle": "🧩",
    "swing": "🛝", "slide": "🛝", "seesaw": "🛝", "trampoline": "🤸",
    "gift": "🎁", "present": "🎁", "party": "🎉", "birthday": "🎂",
    "balloon": "🎈", "crown": "👑", "cape": "🦸", "mask": "🎭",
    "treasure": "💰", "magic": "✨", "book": "📖", "pencil": "✏️",
    "crayon": "🖍️", "scissors": "✂️", "glue": "🧴", "ruler": "📏",
    "backpack": "🎒", "lunchbox": "🍱", "toothbrush": "🪥", "toothpaste": "🧴",
    "blanket": "🛏️", "pillow": "🛏️", "bathtub": "🛁",
    # time
    "morning": "🌅", "afternoon": "🌤️", "evening": "🌆", "night": "🌙",
    "day": "☀️", "week": "📅", "month": "📅", "year": "📅",
    "today": "📅", "tomorrow": "📅", "yesterday": "📅",
    "summer": "☀️", "winter": "❄️", "spring": "🌸", "autumn": "🍂",
    "fall": "🍂", "christmas": "🎄", "holiday": "🏖️", "weekend": "🎉",
    # verbs
    "run": "🏃", "walk": "🚶", "jump": "🤸", "hop": "🐰", "skip": "🤸",
    "dance": "💃", "sing": "🎤", "swim": "🏊", "fly": "🕊️", "climb": "🧗",
    "crawl": "🐛", "ride": "🚴", "drive": "🚗", "eat": "🍽️", "drink": "🥤",
    "sleep": "😴", "wake": "⏰", "wash": "🧼", "brush": "🪥", "clean": "🧹",
    "cook": "👨‍🍳", "bake": "🧁", "draw": "🎨", "paint": "🖌️", "read": "📖",
    "write": "✍️", "listen": "👂", "watch": "👀", "play": "⚽", "laugh": "😂",
    "cry": "😢", "smile": "😊", "hug": "🤗", "kiss": "😘", "wave": "👋",
    "clap": "👏", "point": "👉", "sit": "🪑", "stand": "🧍", "fall": "🍂",
    "catch": "🧤", "throw": "🤾", "push": "🫸", "pull": "🫷", "open": "🚪",
    "close": "🚪", "help": "🤝", "share": "🤝", "give": "🎁", "take": "🤲",
    "make": "🛠️", "build": "🧱", "fix": "🔧", "look": "👀", "see": "👁️",
    "hear": "👂", "smell": "👃", "taste": "👅", "think": "🤔", "know": "💡",
    "find": "🔍", "hide": "🙈", "seek": "🔍", "wait": "⏳", "come": "👋",
    "go": "🚶", "stop": "✋", "start": "🚦", "turn": "🔄", "try": "💪",
    "ask": "❓", "answer": "💬", "call": "📞", "talk": "💬", "say": "💬",
    "tell": "💬", "shout": "📣", "whisper": "🤫",
    # adjectives / feelings
    "happy": "😊", "sad": "😢", "angry": "😠", "scared": "😨", "afraid": "😨",
    "excited": "🤩", "tired": "😴", "sleepy": "😴", "hungry": "😋",
    "thirsty": "🥵", "sick": "🤒", "ill": "🤒", "brave": "🦁", "kind": "💛",
    "nice": "😊", "funny": "🤣", "silly": "🤪", "clever": "🧠",
    "friendly": "🤝", "lovely": "🥰", "cute": "🥰", "beautiful": "🌸",
    "pretty": "🌸", "great": "👍", "fantastic": "🌟", "brilliant": "✨",
    "super": "🌟", "big": "🐘", "small": "🐜", "little": "🐣", "huge": "🐘",
    "tiny": "🐜", "fat": "🐷", "thin": "🦒", "tall": "🦒", "short": "🐜",
    "long": "🐍", "fast": "🐆", "slow": "🐢", "hot": "🔥", "cold": "🧊",
    "warm": "🌤️", "cool": "😎", "soft": "🐑", "hard": "🪨", "loud": "📢",
    "quiet": "🤫", "noisy": "📢", "dirty": "🧹", "clean": "✨", "wet": "💧",
    "dry": "🌵", "heavy": "🏋️", "light": "💡", "strong": "💪", "weak": "🐣",
    "young": "👶", "old": "👴", "new": "✨", "yummy": "😋", "yucky": "🤢",
    "naughty": "😈", "cheeky": "😜", "grumpy": "😠", "cozy": "🛋️",
    "snug": "🛋️", "rainbow": "🌈", "magic": "✨", "special": "🌟",
    "favourite": "❤️", "favorite": "❤️", "surprised": "😲", "proud": "😌",
    "lonely": "😔", "worried": "😟", "shy": "🙈", "helpful": "🤝",
    "polite": "🙏", "careful": "⚠️", "dangerous": "⚠️", "safe": "🛡️",
    "secret": "🤫", "ready": "✅", "busy": "🏃", "free": "🕊️",
    "full": "🍽️", "empty": "🫙", "open": "🚪", "closed": "🚪",
    "lost": "🧭", "broken": "💔", "different": "🔀", "same": "🟰",
    "next": "➡️", "last": "⏮️", "first": "1️⃣", "second": "2️⃣",
    "third": "3️⃣",
    # colors
    "red": "🔴", "blue": "🔵", "yellow": "🟡", "green": "🟢",
    "orange": "🟠", "purple": "🟣", "pink": "🩷", "brown": "🟤",
    "black": "⚫", "white": "⚪", "grey": "⚪", "gray": "⚪",
    "gold": "🟡", "silver": "⚪",
    # misc
    "hello": "👋", "hi": "👋", "bye": "👋", "goodbye": "👋",
    "goodnight": "🌙", "please": "🙏", "thanks": "🙏", "sorry": "😔",
    "welcome": "🤗", "yay": "🎉", "wow": "😲", "hooray": "🎉",
    "oops": "😅", "okay": "👌", "yes": "✅", "no": "❌",
    "friend": "🧑‍🤝‍🧑", "friendship": "🤝", "love": "❤️",
    "kiss": "😘", "hug": "🤗", "smile": "😊", "laugh": "😂",
    "tummy": "🫃", "potty": "🚽", "dummy": "🍼", "nappy": "🧷",
    "pram": "👶", "pushchair": "👶", "wellies": "🥾", "trainers": "👟",
    "jumper": "🧥", "pyjamas": "🛏️", "biscuit": "🍪", "crisps": "🍟",
    "chips": "🍟", "sweets": "🍬", "lolly": "🍭", "lollipop": "🍭",
    "nursery": "🏫", "cinema": "🎬", "film": "🎬", "football": "⚽",
    "swimming": "🏊", "picnic": "🧺", "paddling": "🏊", "sandpit": "🏖️",
    "brolly": "☂️", "suncream": "🧴", "blankie": "🛏️", "lunchbox": "🍱",
    "firefighter": "👩‍🚒", "police": "👮", "episode": "📺", "cartoon": "📺",
    "telly": "📺", "superhero": "🦸", "adventure": "🗺️", "treasure": "💰",
    "costume": "👗", "invitation": "💌", "party": "🎉",
}

# Map ECDICT part-of-speech abbreviations to a short, child-friendly label.
POS_MAP = {
    "n": "n.", "v": "v.", "vt": "v.", "vi": "v.", "a": "adj.", "adj": "adj.",
    "ad": "adv.", "adv": "adv.", "prep": "prep.", "pron": "pron.",
    "conj": "conj.", "num": "num.", "int": "interj.", "interj": "interj.",
    "art": "art.", "aux": "aux.", "abbr": "abbr.", "pl": "pl.", "pref": "pref.",
    "suf": "suf.",
}

POS_PREFIX = re.compile(
    r"^(n|v|vt|vi|a|adj|ad|adv|prep|pron|conj|num|int|interj|art|aux|abbr|pl|pref|suf)\.\s*",
    re.IGNORECASE,
)
TECH_LINE = re.compile(r"^\s*\[[^\]]+\]")
BRACKET = re.compile(r"\[[^\]]{1,40}\]")
SPACES = re.compile(r"[ \t\u00a0]+")
BAD_CHARS = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")

def clean(value: str) -> str:
    value = BAD_CHARS.sub("", value or "")
    value = value.replace("\r", " ").replace("\n", " ").replace("\t", " ")
    value = SPACES.sub(" ", value)
    return value.strip()

def num(value: str) -> int:
    try:
        n = int(value)
        return n if n > 0 else 0
    except (TypeError, ValueError):
        return 0

def sanitize_senses(text: str) -> str | None:
    text = BRACKET.sub("", text)
    text = text.replace("...", "…")
    parts = [p.strip() for p in re.split(r"[,，;；]", text) if p.strip()]
    kept: list[str] = []
    for part in parts:
        part = part.strip("。. ")
        if not part or part in kept:
            continue
        if any(term in part for term in BANNED_SENSE_TERMS):
            continue
        if len(part) > 18:
            part = part[:18]
        kept.append(part)
        if len(kept) >= 2:
            break
    if not kept:
        return None
    return "；".join(kept)

def extract_meaning(translation: str) -> tuple[str | None, str] | None:
    source = (translation or "").replace("\\n", "\n").replace("\\r", "")
    lines = [clean(line) for line in source.splitlines()]
    for line in lines:
        if not line or TECH_LINE.match(line):
            continue
        pos = None
        m = POS_PREFIX.match(line)
        if m:
            pos = POS_MAP.get(m.group(1).lower(), m.group(1).lower() + ".")
            line = line[m.end():].strip()
        line = line.replace("(= do not)", "").strip()
        if not line:
            continue
        meaning = sanitize_senses(line)
        if meaning:
            return pos, meaning
    return None

UNSAFE_DEF_TERMS = (
    "sex", "sexual", "fuck", "fucking", "shit", "porn", "penis", "vagina",
    "rape", "rapist", "prostitute", "whore", "slut", "nigger", "faggot",
    "masturbat", "orgasm", "erection", "cocaine", "heroin", "methamphetamine",
)

def sanitize_definition_en(definition: str) -> str:
    """Keep at most two short English definition lines from ECDICT (WordNet/Webster)."""
    source = (definition or "").replace("\\n", "\n").replace("\\r", "")
    kept: list[str] = []
    for raw_line in source.splitlines():
        line = clean(BRACKET.sub("", raw_line))
        if not line or TECH_LINE.match(raw_line):
            continue
        lower = line.lower()
        if any(term in lower for term in UNSAFE_DEF_TERMS):
            continue
        line = line.replace("...", "…")
        if len(line) > 150:
            line = line[:147].rstrip() + "…"
        if line not in kept:
            kept.append(line)
        if len(kept) >= 2:
            break
    return "; ".join(kept)[:240]


def band(frq: int, bnc: int) -> int:
    n = frq or bnc
    if n <= 300:
        return 1
    if n <= 900:
        return 2
    if n <= 1800:
        return 3
    if n <= 3000:
        return 4
    if n <= 4500:
        return 5
    return 6

def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    source = Path(sys.argv[1])
    dest = Path(sys.argv[2])
    dest.parent.mkdir(parents=True, exist_ok=True)

    selected_rows: dict[str, dict] = {}
    banned_rows: dict[str, dict] = {}
    with source.open(encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        for row in reader:
            word = (row.get("word") or "").strip()
            if not word:
                continue
            lower = word.lower()
            if word != lower and lower not in KID_WORDS and lower not in OVERRIDES and lower not in EXTRA_ENTRIES and lower not in EMOJI:
                continue
            word = lower
            if word in BANNED:
                banned_rows[word] = row
                continue
            if not re.fullmatch(r"[a-z][a-z'\-]{0,23}", word):
                continue
            frq = num(row.get("frq", ""))
            bnc = num(row.get("bnc", ""))
            tags = set((row.get("tag") or "").split())
            collins = num(row.get("collins", ""))
            oxford = (row.get("oxford") or "").strip() == "1"
            in_freq = (0 < frq <= 6000) or (0 < bnc <= 6000)
            in_kid = word in KID_WORDS or word in OVERRIDES or word in EMOJI
            in_edu = ("zk" in tags or "gk" in tags) and (oxford or collins >= 3)
            if not (in_freq or in_kid or in_edu):
                continue
            selected_rows[word] = row

    # Forms of banned lemmas must also be blocked.
    banned_forms = set(BANNED)
    for row in banned_rows.values():
        for item in (row.get("exchange") or "").split("/"):
            if ":" in item:
                kind, form = item.split(":", 1)
                banned_forms.add(form.lower())
                if kind == "0":
                    banned_forms.add(form.lower())

    # If a selected word is only an inflected form of another selected lemma, drop it in
    # favour of the lemma.  This makes "running" resolve to "run", which is better for SRS.
    selected_lemma_set = set(selected_rows.keys())
    output: dict[str, tuple[str, str, str, str, int, str, str, str]] = {}

    def add_entry(word: str, row: dict, *, meaning: str | None = None, pos: str | None = None,
                  emoji: str | None = None, level: int | None = None) -> None:
        translation = row.get("translation") or ""
        parsed = extract_meaning(translation)
        chosen_meaning = meaning
        chosen_pos = pos
        if chosen_meaning is None:
            if parsed is None:
                return
            chosen_pos, chosen_meaning = parsed
        if word in OVERRIDES:
            chosen_pos, chosen_meaning = OVERRIDES[word]
        if word in EXTRA_ENTRIES:
            e = EXTRA_ENTRIES[word]
            if e[1]:
                chosen_meaning = e[1]
            if e[4]:
                chosen_pos = e[4]
            if level is None:
                level = e[3]
        if word in EMOJI:
            emoji = EMOJI[word]
            if word not in EXTRA_ENTRIES and level is None:
                level = min(level or 2, 2)
        phonetic = clean(row.get("phonetic") or "") or None
        if word in EXTRA_ENTRIES and EXTRA_ENTRIES[word][0]:
            phonetic = EXTRA_ENTRIES[word][0]
        if level is None:
            level = band(num(row.get("frq", "")), num(row.get("bnc", "")))
            if word in KID_WORDS:
                level = min(level, 2)
        forms: list[str] = []
        for item in (row.get("exchange") or "").split("/"):
            if ":" not in item:
                continue
            kind, form = item.split(":", 1)
            form = clean(form).lower()
            if kind in {"p", "d", "i", "3", "r", "t", "s"} and form and re.fullmatch(r"[a-z'\-]+", form):
                if form != word and form not in forms:
                    forms.append(form)
        meaning_clean = clean(chosen_meaning)
        if not meaning_clean:
            return
        if len(meaning_clean) > 80:
            meaning_clean = meaning_clean[:80]
        definition_en = sanitize_definition_en(row.get("definition") or "")
        output[word] = (
            word,
            clean(phonetic or ""),
            meaning_clean,
            emoji or "",
            str(level),
            clean(chosen_pos or ""),
            ",".join(forms),
            definition_en,
        )

    for word, row in sorted(selected_rows.items()):
        if word in banned_forms:
            continue
        exchange = row.get("exchange") or ""
        lemma = None
        for item in exchange.split("/"):
            if item.startswith("0:"):
                lemma = item[2:].strip().lower()
                break
        if (lemma and lemma != word and lemma in selected_lemma_set
                and word not in KID_WORDS and word not in OVERRIDES and word not in EXTRA_ENTRIES):
            # The lemma row will list this inflected form.
            continue
        add_entry(word, row)

    # Entries that were not in ECDICT at all.
    for word, extra in EXTRA_ENTRIES.items():
        if word in output:
            continue
        # If the word exists in ECDICT but was not selected, synthesize a row.
        row = selected_rows.get(word) or banned_rows.get(word) or {}
        add_entry(word, row, meaning=extra[1], pos=extra[4], emoji=extra[2], level=extra[3])

    # Remove any accidental duplicate / banned entries.
    output = {w: e for w, e in output.items() if w not in banned_forms}

    # Sort by band, then word.  This makes distractors for young learners easier to draw
    # from the same band.
    ordered = sorted(output.values(), key=lambda e: (int(e[4]), e[0]))
    dest.write_text(
        "# Derived from ECDICT (https://github.com/skywind3000/ECDICT), MIT License.\n"
        "# Format: word<TAB>phonetic<TAB>meaningZh<TAB>emoji<TAB>level<TAB>pos<TAB>forms<TAB>definitionEn\n"
        + "\n".join("\t".join(field for field in entry) for entry in ordered)
        + "\n",
        encoding="utf-8",
    )
    print(f"wrote {len(ordered)} entries to {dest}")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())

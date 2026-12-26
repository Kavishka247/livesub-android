# LiveSub — දුරකථනය තුළම ක්‍රියාත්මක වන පරීක්ෂණය

මෙය `on-device-whisper-prototype` branch එකේ පමණක් ඇති වෙනම පරීක්ෂණ මාර්ගයකි. `main` branch එකේ දැනට වැඩ කරන server/audio/overlay ක්‍රමය වෙනස් නොකරයි.

## මේ branch එකෙන් කරන දේ

- whisper.cpp v1.9.6 Android NDK හරහා native library එකක් ලෙස build කිරීම.
- 16 kHz mono PCM16 audio කොටස් දුරකථනය තුළම හඳුනාගැනීම.
- Whisper tiny multilingual model එක app-private storage වෙත පරිශීලකයා ඉල්ලූ විට පමණක් download කිරීම.
- Auto language detection හෝ පරිශීලකයා තෝරාගත් source language භාවිතා කිරීම.

## තවම නොකරන දේ

- මෙය තවම LiveSub playback capture/overlay pipeline එකට සම්බන්ධ කර නැත.
- මෙය speech-to-text පමණි; පරිවර්තනය නොකරයි.
- Google ML Kit on-device translation ලැයිස්තුවේ Sinhala සහ Malayalam නොමැත. Tamil ඇතුළු තවත් භාෂා කිහිපයක් තිබේ. ඒ නිසා ML Kit එක පමණක් යොදාගෙන අපේ සියලු භාෂා අවශ්‍යතාව සපුරාලිය නොහැක.
- Gemma 3n/TranslateGemma වැනි දුරකථන පරිවර්තන මාදිලියක් 4 GB RAM දුරකථනයේ ගුණාත්මකභාවය, මතකය, වේගය සහ බලපත්‍රය වෙනම පරීක්ෂා කළ යුතුය.

## Model download

පරීක්ෂණයේදී භාවිතා කරන Whisper tiny multilingual model එක පළමු වරට download කිරීමට අවශ්‍ය වේ. එය සම්පූර්ණයෙන් offline වන්නේ model එක download කළ පසුව පමණි. මෙම model එක කුඩා/වේගවත් පරීක්ෂණ model එකක් වන අතර චිත්‍රපට මට්ටමේ ගුණාත්මකභාවය සහතික නොකරයි.

## ආරක්ෂිත සීමාව

මෙය පරීක්ෂණ branch එකක් පමණි. Android දුරකථනයක සැබෑ performance, battery, RAM, Sinhala/Tamil/Malayalam recognition සහ continuous playback capture තහවුරු කරන තුරු production app එකට merge නොකරන්න.

LiveSub — Android Floating Overlay Starter (v0.2)

මෙම package එක Android Studio project source code එකයි. මෙය දැනට install කළ හැකි APK එකක් නොවේ.

මෙම අදියරේ අරමුණ:
- Android හි "Display over other apps" permission ඉල්ලීම
- වෙනත් apps මත floating subtitle preview එකක් පෙන්වීම
- App එකෙන් overlay එක start/stop කිරීම

වැදගත් සීමාව:
මෙම version එක වීඩියෝවක audio එක අල්ලාගන්නේවත් translate කරන්නේවත් නැහැ. පෙන්වන්නේ sample subtitle එකක් පමණයි.
ඊළඟට Android audio capture (MediaProjection / playback capture), speech recognition සහ translation service එක සම්බන්ධ කළ යුතුයි.
සමහර video apps audio capture අවහිර කරනවා. ඒ නිසා සියලු apps වල වැඩ කරන බවට සහතික විය නොහැක.

Build කරන ආකාරය:
1. Android Studio සහ Android SDK 35 සහිත computer එකක project එක open කරන්න.
2. Gradle sync කරන්න.
3. Android phone එක USB debugging මඟින් connect කර Run කරන්න.
4. Phone එකේ LiveSub open කර "Allow display over other apps" දෙන්න.
5. "Start floating subtitle preview" තෝරන්න. Home screen එකට ගොස් overlay එක පරීක්ෂා කරන්න.
6. නවත්වන්න app එකට ආපසු ගොස් Stop තෝරන්න.

Android Studio build output එක APK ලෙස export කළ හැක.
Google Play release කිරීමට foreground-service policy, privacy disclosures සහ permissions පිළිබඳ අමතර review අවශ්‍ය විය හැක.

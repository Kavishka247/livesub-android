LiveSub — Phone-only cloud APK build guide

මෙම ZIP එක Android Studio project source එකක් සහ GitHub Actions cloud build workflow එකක් අඩංගු කරයි.
APK එක ZIP එක තුළ දැනටමත් නැත. GitHub cloud runner එක build කර APK artifact එකක් ලබාදෙයි.

Phone එකෙන් build කරන සරල මාර්ගය:
1. GitHub account එකක් නැත්නම් github.com හි නොමිලේ account එකක් සාදන්න.
2. Browser එකෙන් GitHub හි New repository තෝරා `livesub-android` නමින් Public හෝ Private repository එකක් සාදන්න.
3. මේ ZIP එක phone එකෙන් extract කරන්න.
4. Extract කළ project එකේ සියලුම files/folders ( .github folder එකත් ඇතුළුව) GitHub repository එකට upload කරන්න. GitHub website එකේ Add file > Upload files භාවිතා කරන්න. Root එකේ settings.gradle.kts, build.gradle.kts, gradle.properties සහ app/ තිබිය යුතුයි.
5. Upload/commit කළ පසු repository එකේ Actions tab එකට යන්න. `Build LiveSub APK` workflow-ийг තෝроලා Run workflow කරන්න (push එකෙන් automatic run එකත් වෙයි).
6. Build සාර්ථක වූ විට workflow run එකේ Artifacts කොටසින් `LiveSub-debug-APK` download කරන්න.
7. ZIP artifact එක extract කර `app-debug.apk` install කරන්න. Android එක අසන විට browser/file manager එකට "Install unknown apps" අවසරය දෙන්න.

වැදගත්:
- GitHub account එක සහ internet connection එක අවශ්‍යයි.
- Build එක fail වුණොත් Actions run එකේ error message එක බලන්න; error එක screenshot/text ලෙස එවන්න.
- මෙය debug APK එකකි, Play Store release එකක් නොවේ.
- මෙම app build එක overlay demo එකක් පමණි. වීඩියෝ audio capture, speech recognition, translation backend සහ privacy controls තවම implement කර නැත.
- Android 16 සහ සියලුම video apps සමඟ සාර්ථකව ක්‍රියාකරන බවට තහවුරු කර නැත. සමහර apps audio capture අවහිර කරයි.

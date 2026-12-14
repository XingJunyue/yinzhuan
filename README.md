# 音转

安卓上把 FLAC（以及 WAV、ALAC/M4A、OGG 等手机能解码的格式）转成 MP3：

- 默认 320kbps CBR，44.1 kHz（48 kHz 的源保持 48 kHz）
- 保留封面和歌曲信息（标题、歌手、专辑、年份、音轨号等，写成 ID3v2.3）
- 单个文件不超过 45 MiB；超了才自动降到刚好放得下的码率
- 多选批量转换，也可以从别的 app「分享」进来
- 输出到 音乐/音转 文件夹

编码器：LAME 3.100（LGPL，源码在 `app/src/main/cpp/lame`，许可见该目录 COPYING）。

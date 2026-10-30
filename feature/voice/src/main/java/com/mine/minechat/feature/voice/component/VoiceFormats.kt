package com.mine.minechat.feature.voice.component

/**
 * 常见音频容器格式（顺序 = 推荐度）。
 *
 * mp3 兼容面最广作默认；wav 无损且服务端最不容易判错；pcm 裸流需播放端自己补头。
 *
 * 详情页用「点一行循环切换」而不是弹层选：这个字段改动频率极低，
 * 为它开一个弹层不划算；循环切换在小集合上最省操作。
 */
internal val VoiceFormats = listOf("mp3", "wav", "opus", "aac", "flac", "pcm")

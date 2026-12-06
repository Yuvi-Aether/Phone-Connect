# Yuvi-Aether (Kotlin Multiplatform)

I am Yuvraj Shiyani, a third-year Computer Engineering student at GEC Modasa in India, where I began studying in 2024. I am currently taking Harvard's CS50x course to strengthen my problem-solving skills and learn how to approach programming challenges systematically.

My main programming languages are C, Kotlin, and Java, and I have some experience with JavaScript. I am currently a student developing academic and personal projects. I have completed a local timetable generator using .NET Framework for my college, which is awaiting delivery.

I use AI to assist with coding while taking responsibility for the project's direction. My goal is to plan the work, review the generated code carefully, and test whether the result meets the intended requirements.

**MOTIVATION**

Recently, I developed LANShare for a college submission, allowing devices to share files over a local network. This inspired me to build another application without a cloud requirement. An application I previously used connected Android to Windows but required a specific manufacturer's phone.

**Phone Connect**

I therefore built Phone Connect to connect Android phones with Windows computers locally, without requiring cloud services. It supports Android 7.0 or newer and Windows 10 or 11 on x64 systems.

Phone Connect uses encrypted TLS 1.2 connections for approval-based file transfers and other communication. It automatically synchronizes clipboard text from PC to phone, while sending text from phone to PC is manual. It also supports phone screen mirroring, permitted keyboard and mouse control, and using the phone as a gamepad. The phone can serve as a webcam for video calls in Windows applications that support its DirectShow virtual camera.

Phone Connect uses Kotlin Multiplatform, Compose Multiplatform, Material 3, Coroutines, TCP/TLS and UDP, Android APIs, JNA, C++, DirectShow, ViGEmBus, and Gradle. These technologies support shared interfaces and logic alongside platform-specific features. Gamepad functionality requires the ViGEmBus driver on Windows.

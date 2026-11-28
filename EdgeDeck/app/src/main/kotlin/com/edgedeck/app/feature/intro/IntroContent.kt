package com.edgedeck.app.feature.intro

/** One page of the "How to use EdgeDeck" guide. Pure data so it can be unit-tested. */
data class IntroPage(val title: String, val lead: String, val points: List<String>)

object IntroContent {
    val pages: List<IntroPage> = listOf(
        IntroPage(
            title = "Welcome to EdgeDeck",
            lead = "Chat with AI models that run entirely on your phone.",
            points = listOf(
                "Models run on this device's CPU, GPU or NPU — your chats, photos and recordings stay here.",
                "EdgeDeck ships no model: you add one first (next page).",
                "No telemetry. The network is used only when you browse or download models, or check for updates.",
            ),
        ),
        IntroPage(
            title = "1 · Get a model",
            lead = "Open Library to add a .litertlm model.",
            points = listOf(
                "Hugging Face tab: search, open a model and download a .litertlm file. Downloads resume and are checked against the published SHA-256 before import.",
                "On device tab: Import a .litertlm file you already have.",
                "File names hint at the target: “Tensor_G5” is compiled for the Pixel 10 NPU, “sm8850” for the Galaxy S26 NPU; files without a chip name are for CPU/GPU.",
                "Each model card shows what the file supports (vision, audio) and whether it can run on this phone's CPU, GPU and NPU.",
            ),
        ),
        IntroPage(
            title = "2 · Load it on CPU, GPU or NPU",
            lead = "Tap Load… on a model and choose where it runs.",
            points = listOf(
                "CPU — works with any compatible model; slowest.",
                "GPU — usually faster (OpenCL on Tensor and Adreno GPUs).",
                "NPU — Tensor TPU on Pixel 10, Hexagon NPU on Snapdragon. Only works with a model compiled for this exact chip.",
                "If a backend fails you'll see Error with the real message. EdgeDeck never switches backends behind your back — pick another one yourself.",
                "Home shows each backend's status: Available → Supported → Initialized → Inference active → Telemetry confirmed.",
            ),
        ),
        IntroPage(
            title = "3 · Chat",
            lead = "Type a message and tap Send; replies stream in as they're generated.",
            points = listOf(
                "Stop ends a reply early. The drawer (☰) holds all your chats.",
                "The model chip at the top switches models; each model remembers its backend and settings.",
                "The sliders button sets temperature, top-k, top-p, seed and the system prompt — for this chat or as the model's defaults.",
            ),
        ),
        IntroPage(
            title = "4 · Images and audio",
            lead = "If the loaded model can see or hear, Chat shows extra buttons.",
            points = listOf(
                "Photo: pick images from your gallery.",
                "Camera: take a picture.",
                "Mic: record up to 30 seconds of audio.",
                "They are sent together with your text. If a model has no vision or audio encoder, the buttons stay hidden and Chat tells you why.",
            ),
        ),
        IntroPage(
            title = "5 · Live mode",
            lead = "Tap the waveform button in Chat to talk with the model hands-free.",
            points = listOf(
                "Just speak — when you pause, your voice (and the camera view, if the model supports images) is sent.",
                "The reply is read aloud by your phone's text-to-speech. Talk over it to interrupt.",
                "Mute and camera buttons are on screen. Everything runs on the phone.",
            ),
        ),
        IntroPage(
            title = "6 · Performance and settings",
            lead = "See what really happened, and tune the runtime.",
            points = listOf(
                "Performance shows measured load time, time to first token, tokens per second, memory and temperature. Anything EdgeDeck can't measure says Unavailable — never a made-up number.",
                "Settings holds runtime options (threads, context size, vision/audio backends) and Updates, which checks GitHub for a newer EdgeDeck.",
                "Reopen this guide anytime from Settings → About → How to use EdgeDeck.",
            ),
        ),
    )
}

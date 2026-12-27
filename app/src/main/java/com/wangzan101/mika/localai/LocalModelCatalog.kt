package com.wangzan101.mika.localai

/** Curated top-tier ungated on-device models (.litertlm) from Hugging Face litert-community. */
data class LocalModelSpec(
    val id: String,
    val name: String,
    val badge: String,
    val description: String,
    val sizeLabel: String,
    val minRamGb: Int,
    val fileName: String,
    val downloadUrl: String,
    val preferGpu: Boolean = true,
)

object LocalModelCatalog {
    val models: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = "gemma-4-e4b-local",
            name = "Gemma 4 E4B IT",
            badge = "Flagship · Best Arabic & General",
            description = "Google's top on-device multimodal flagship (3.66 GB, ideal for 8–12 GB RAM phones).",
            sizeLabel = "3.66 GB",
            minRamGb = 8,
            fileName = "gemma-4-E4B-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
            preferGpu = true,
        ),
        LocalModelSpec(
            id = "gemma-4-e2b-local",
            name = "Gemma 4 E2B IT",
            badge = "Fast & Balanced",
            description = "Lighter, faster Gemma 4 model with low battery usage and strong Arabic/English quality.",
            sizeLabel = "2.6 GB",
            minRamGb = 6,
            fileName = "gemma-4-E2B-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            preferGpu = true,
        ),
        LocalModelSpec(
            id = "phi-4-mini-reasoning-local",
            name = "Phi-4 Mini Reasoning",
            badge = "Coding & Logic Champion",
            description = "Microsoft's top compact model for coding, math, and structured reasoning offline.",
            sizeLabel = "2.5 GB",
            minRamGb = 6,
            fileName = "phi-4-mini-reasoning.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Phi-4-mini-reasoning/resolve/main/model.litertlm",
            preferGpu = true,
        ),
        LocalModelSpec(
            id = "deepseek-r1-qwen-1.5b-local",
            name = "DeepSeek-R1 Distill Qwen 1.5B",
            badge = "Deep Step-by-Step Thinking",
            description = "Distilled DeepSeek-R1 reasoning engine for logical problem-solving at compact size.",
            sizeLabel = "1.8 GB",
            minRamGb = 4,
            fileName = "DeepSeek-R1-Distill-Qwen-1.5B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm",
            preferGpu = false,
        ),
        LocalModelSpec(
            id = "qwen-2.5-1.5b-local",
            name = "Qwen 2.5 1.5B Instruct",
            badge = "Fast Arabic & Everyday Tasks",
            description = "Alibaba's compact instruction model with strong Arabic fluency and fast speed.",
            sizeLabel = "1.6 GB",
            minRamGb = 4,
            fileName = "Qwen2.5-1.5B-Instruct.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
            preferGpu = false,
        ),
        LocalModelSpec(
            id = "qwen-3-0.6b-local",
            name = "Qwen 3 0.6B",
            badge = "Ultra-Light · Instant Speed",
            description = "Tiny 600 MB next-gen Qwen 3 model for instant responses on any phone.",
            sizeLabel = "0.6 GB",
            minRamGb = 3,
            fileName = "Qwen3-0.6B.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            preferGpu = true,
        ),
    )

    fun byId(id: String): LocalModelSpec? = models.firstOrNull { it.id == id }
}

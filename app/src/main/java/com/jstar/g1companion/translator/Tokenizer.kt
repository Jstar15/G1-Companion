package com.jstar.g1companion.translator

import java.util.Arrays

class Tokenizer(vocabFile: String, private val mode: Int) {
    private val spProcessor: SentencePieceProcessorJava = SentencePieceProcessorJava()
    private val languagesNLLB = arrayOf(
        "ace_Arab", "ace_Latn", "acm_Arab", "acq_Arab", "aeb_Arab", "afr_Latn", "ajp_Arab", "aka_Latn", "amh_Ethi", "apc_Arab", "arb_Arab", "ars_Arab", "ary_Arab", "arz_Arab", "asm_Beng", "ast_Latn", "awa_Deva", "ayr_Latn", "azb_Arab", "azj_Latn", "bak_Cyrl", "bam_Latn", "ban_Latn", "bel_Cyrl", "bem_Latn", "ben_Beng", "bho_Deva", "bjn_Arab", "bjn_Latn", "bod_Tibt", "bos_Latn", "bug_Latn", "bul_Cyrl", "cat_Latn", "ceb_Latn", "ces_Latn", "cjk_Latn", "ckb_Arab", "crh_Latn", "cym_Latn", "dan_Latn", "deu_Latn", "dik_Latn", "dyu_Latn", "dzo_Tibt", "ell_Grek", "eng_Latn", "epo_Latn", "est_Latn", "eus_Latn", "ewe_Latn", "fao_Latn", "pes_Arab", "fij_Latn", "fin_Latn", "fon_Latn", "fra_Latn", "fur_Latn", "fuv_Latn", "gla_Latn", "gle_Latn", "glg_Latn", "grn_Latn", "guj_Gujr", "hat_Latn", "hau_Latn", "heb_Hebr", "hin_Deva", "hne_Deva", "hrv_Latn", "hun_Latn", "hye_Armn", "ibo_Latn", "ilo_Latn", "ind_Latn", "isl_Latn", "ita_Latn", "jav_Latn", "jpn_Jpan", "kab_Latn", "kac_Latn", "kam_Latn", "kan_Knda", "kas_Arab", "kas_Deva", "kat_Geor", "knc_Arab", "knc_Latn", "kaz_Cyrl", "kbp_Latn", "kea_Latn", "khm_Khmr", "kik_Latn", "kin_Latn", "kir_Cyrl", "kmb_Latn", "kon_Latn", "kor_Hang", "kmr_Latn", "lao_Laoo", "lvs_Latn", "lij_Latn", "lim_Latn", "lin_Latn", "lit_Latn", "lmo_Latn", "ltg_Latn", "ltz_Latn", "lua_Latn", "lug_Latn", "luo_Latn", "lus_Latn", "mag_Deva", "mai_Deva", "mal_Mlym", "mar_Deva", "min_Latn", "mkd_Cyrl", "plt_Latn", "mlt_Latn", "mni_Beng", "khk_Cyrl", "mos_Latn", "mri_Latn", "zsm_Latn", "mya_Mymr", "nld_Latn", "nno_Latn", "nob_Latn", "npi_Deva", "nso_Latn", "nus_Latn", "nya_Latn", "oci_Latn", "gaz_Latn", "ory_Orya", "pag_Latn", "pan_Guru", "pap_Latn", "pol_Latn", "por_Latn", "prs_Arab", "pbt_Arab", "quy_Latn", "ron_Latn", "run_Latn", "rus_Cyrl", "sag_Latn", "san_Deva", "sat_Beng", "scn_Latn", "shn_Mymr", "sin_Sinh", "slk_Latn", "slv_Latn", "smo_Latn", "sna_Latn", "snd_Arab", "som_Latn", "sot_Latn", "spa_Latn", "als_Latn", "srd_Latn", "srp_Cyrl", "ssw_Latn", "sun_Latn", "swe_Latn", "swh_Latn", "szl_Latn", "tam_Taml", "tat_Cyrl", "tel_Telu", "tgk_Cyrl", "tgl_Latn", "tha_Thai", "tir_Ethi", "taq_Latn", "taq_Tfng", "tpi_Latn", "tsn_Latn", "tso_Latn", "tuk_Latn", "tum_Latn", "tur_Latn", "twi_Latn", "tzm_Tfng", "uig_Arab", "ukr_Cyrl", "umb_Latn", "urd_Arab", "uzn_Latn", "vec_Latn", "vie_Latn", "war_Latn", "wol_Latn", "xho_Latn", "ydd_Hebr", "yor_Latn", "yue_Hant", "zho_Hans", "zho_Hant", "zul_Latn"
    )
    private val DICTIONARY_LENGTH = 256000

    companion object {
        const val NLLB = 0
        const val NLLB_FIXED = 1
        const val SEAMLESS = 2
        const val MADLAD = 3
        const val MADLAD_FIXED = 4
    }

    init {
        spProcessor.Load(vocabFile)
    }

    /** Frees the native SentencePiece processor. Safe to call more than once. */
    fun close() {
        spProcessor.close()
    }

    /** Longest token sequence each mode can accept before its fixed-size padding overflows. */
    private fun maxTokensForMode(): Int = when (mode) {
        SEAMLESS -> 512 - 2
        NLLB_FIXED -> 256 - 2
        MADLAD_FIXED -> 128 - 1
        else -> 480 // NLLB/MADLAD: bounded so a runaway input cannot build a giant encoder tensor
    }

    fun tokenize(srcLanguage: String, tgtLanguage: String, text: String): TokenizerResult {
        var processedText = text
        if (mode == MADLAD || mode == MADLAD_FIXED) {
            processedText = "<2$tgtLanguage> $text"
        }

        // A long paragraph used to overflow the fixed-size padding arrays below and throw
        // ArrayIndexOutOfBoundsException. Clamp here, once, for every mode.
        val maxTokens = maxTokensForMode()
        val encoded = spProcessor.encode(processedText)
        val ids = if (encoded.size > maxTokens) {
            android.util.Log.w(
                "Tokenizer",
                "Input produced ${encoded.size} tokens; clamping to $maxTokens"
            )
            encoded.copyOf(maxTokens)
        } else {
            encoded
        }

        if (mode != MADLAD && mode != MADLAD_FIXED) {
            for (i in ids.indices) {
                ids[i] = ids[i] + 1
                if (mode == NLLB || mode == NLLB_FIXED) {
                    when (ids[i]) {
                        1 -> ids[i] = 3
                        2 -> ids[i] = 0
                        3 -> ids[i] = 2
                    }
                }
            }
        }

        val eos = PieceToID("</s>")
        val resolvedLanguageId = getLanguageID(srcLanguage)
        if (mode == NLLB || mode == NLLB_FIXED) {
            if (resolvedLanguageId < 0) {
                android.util.Log.e("Tokenizer", "Unknown NLLB language '$srcLanguage'; using a safe slot")
            }
        }
        // -1 into the ONNX embedding lookup reads out of bounds, so never let it through.
        val srcLanguageID = if (mode == NLLB || mode == NLLB_FIXED) {
            if (resolvedLanguageId >= 0) resolvedLanguageId else DICTIONARY_LENGTH + 1
        } else {
            resolvedLanguageId
        }
        val idsExtended: IntArray
        if (mode != MADLAD && mode != MADLAD_FIXED) {
            idsExtended = IntArray(ids.size + 2)
            System.arraycopy(ids, 0, idsExtended, 1, ids.size)
            idsExtended[idsExtended.size - 1] = eos
            idsExtended[0] = srcLanguageID
        } else {
            idsExtended = IntArray(ids.size + 1)
            System.arraycopy(ids, 0, idsExtended, 0, ids.size)
            idsExtended[idsExtended.size - 1] = eos
        }

        val attentionMask = IntArray(idsExtended.size)
        Arrays.fill(attentionMask, 1)

        return when (mode) {
            NLLB, MADLAD -> TokenizerResult(idsExtended, attentionMask)
            SEAMLESS -> {
                val idsPadded = IntArray(512)
                System.arraycopy(idsExtended, 0, idsPadded, 0, idsExtended.size)
                val maskPadded = IntArray(512)
                System.arraycopy(attentionMask, 0, maskPadded, 0, attentionMask.size)
                TokenizerResult(idsPadded, maskPadded)
            }
            NLLB_FIXED -> {
                val idsPadded = IntArray(256)
                System.arraycopy(idsExtended, 0, idsPadded, 0, idsExtended.size)
                val maskPadded = IntArray(256)
                System.arraycopy(attentionMask, 0, maskPadded, 0, attentionMask.size)
                TokenizerResult(idsPadded, maskPadded)
            }
            else -> { // MADLAD_FIXED
                val idsPadded = IntArray(128)
                Arrays.fill(idsPadded, 1)
                System.arraycopy(idsExtended, 0, idsPadded, 0, idsExtended.size)
                val maskPadded = IntArray(128)
                System.arraycopy(attentionMask, 0, maskPadded, 0, attentionMask.size)
                TokenizerResult(idsPadded, maskPadded)
            }
        }
    }

    fun PieceToID(token: String): Int {
        return if (mode == NLLB || mode == NLLB_FIXED || mode == MADLAD || mode == MADLAD_FIXED) {
            spProcessor.PieceToID(token)
        } else {
            spProcessor.PieceToID(token) + 1
        }
    }

    fun getLanguageID(language: String): Int {
        if (mode == NLLB || mode == NLLB_FIXED) {
            for (i in languagesNLLB.indices) {
                if (languagesNLLB[i] == language) {
                    return DICTIONARY_LENGTH + i + 1
                }
            }
        }
        return -1
    }

    fun decode(ids: IntArray): String {
        var output = ""
        if (mode != MADLAD && mode != MADLAD_FIXED) {
            for (id in ids) {
                if (id < DICTIONARY_LENGTH && id > 3) {
                    output += spProcessor.IDToPiece(id - 1)
                }
            }
        } else {
            for (id in ids) {
                if (id < DICTIONARY_LENGTH && id > 3) {
                    output += spProcessor.IDToPiece(id)
                }
            }
        }
        
        if (output.isNotEmpty() && output[0] == '▁') {
            output = output.substring(1)
        }
        return output.replace('▁', ' ')
    }
}

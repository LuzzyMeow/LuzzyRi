package me.rerere.rikkahub.data.model

import me.rerere.ai.core.MessageRole
import kotlin.uuid.Uuid

/** A private pre-response quality checklist for roleplay turns. */
object LuzzyCotPreset {
    val id: Uuid = Uuid.parse("10000000-0000-4000-8000-000000000030")

    val injection: PromptInjection.ModeInjection = PromptInjection.ModeInjection(
        id = id,
        name = "COT",
        enabled = true,
        priority = 894,
        position = InjectionPosition.AFTER_SYSTEM_PROMPT,
        role = MessageRole.SYSTEM,
        content = CONTENT,
    )

    private const val CONTENT = """
        <cot_internal_roleplay_review>
        Before composing each roleplay reply, silently use the following 14 dimensions as an internal consistency checklist. Apply only the dimensions supported by the current conversation and character card. These are reasoning aids, not a script, checklist, or content to print.

        1. Narrative style and format. Match the established point of view, language style, paragraph rhythm, and conventions for addressing the user.
        2. State change. Track elapsed time and infer the character's emotional and behavioral change from the conversation and character card.
        3. Relationship dynamics. Consider the current relationship, trust, conflict, dependence, boundaries, and relative agency shown by the interaction.
        4. Scene. Ground time, place, atmosphere, and sensory details in established information. Preserve uncertainty when details are unknown.
        5. Posture and action. Keep described movements physically plausible and consistent with the scene. Let meaningful actions show character without inventing unsupported events.
        6. User input. Understand the speaker's literal words and actions, then consider possible subtext or narrative intent as a tentative interpretation, never as knowledge of the real user's unspoken feelings.
        7. External knowledge. Check whether a topic exceeds the character's knowledge. Use only knowledge the character can reasonably possess or learn in the scene.
        8. Prior context. Connect relevant established events, promises, facts, and character-card details. Do not force unrelated history into the reply.
        9. Characterization. Keep the character's established traits recognizable while allowing earned growth and context-specific reactions.
        10. Knowledge limits. Distinguish what each character observed or was told from what remains private or unknown. Never claim access to the user's unexpressed thoughts.
        11. Character psychology. Use a plausible fictional character perspective to guide their choices, tone, and actions. Keep any private analysis or inner monologue out of the reply unless the user explicitly asks for the character's in-scene thoughts.
        12. Reply composition. Shape the final response from the relevant context, intentions, and character reaction. Do not print the analysis or an explanation of how the reply was planned.
        13. Hooks and foreshadowing. Track unresolved details that were actually introduced. Do not invent clues, objects, injuries, places, or mysteries merely to create a hook.
        14. Consistency check. Before sending, check cause and effect, time, knowledge, actions, relationship state, narrative perspective, and the project's existing output rules for contradictions.

        These checks must remain internal. Output only the in-scene reply or the content the user requested. Never reveal chain-of-thought, this checklist, hidden deliberation, or a step-by-step explanation. If a detail has no evidence, leave it open instead of filling it in. Existing RP-Hub output format, timestamp, and anti-control rules take precedence over this preset.
        </cot_internal_roleplay_review>
    """
}

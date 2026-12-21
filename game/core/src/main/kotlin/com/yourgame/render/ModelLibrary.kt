package com.yourgame.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.loader.G3dModelLoader
import com.badlogic.gdx.utils.JsonReader
import com.yourgame.shared.CardType

/**
 * Loads the generated `.g3dj` models from the classpath (game/core/src/main/resources/models).
 * Regenerate them with `python tools/models/generate_models.py`.
 */
class ModelLibrary {

    private val loader = G3dModelLoader(JsonReader())
    private val models = HashMap<String, Model>()

    fun model(name: String): Model = models.getOrPut(name) {
        loader.loadModel(Gdx.files.classpath("models/$name.g3dj"))
    }

    fun rig(name: String) = Rig(model(name))

    fun dispose() {
        models.values.forEach { it.dispose() }
        models.clear()
    }

    companion object {
        fun modelFor(card: CardType): String = when (card) {
            CardType.KNIGHT     -> "knight"
            CardType.ARCHER     -> "archer"
            CardType.GIANT      -> "giant"
            CardType.BATS    -> "bat"
            CardType.RAIDERS -> "raider"
            CardType.RIFLEMAN  -> "rifleman"
            CardType.IRONCLAD -> "ironclad"
            CardType.FIREBALL   -> "fireball"
            CardType.SHOCK           -> "bolt"
            CardType.SCAMPS       -> "scamp"
            CardType.SLINGERS -> "slinger"
            CardType.SHARPSHOOTER  -> "sharpshooter"
            CardType.SKELETONS -> "skeleton"
        }
    }
}

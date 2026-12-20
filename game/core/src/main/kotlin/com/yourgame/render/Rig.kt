package com.yourgame.render

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.graphics.g3d.ModelInstance
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3

/**
 * A [ModelInstance] whose named nodes can be posed procedurally.
 *
 * Every pose call is *relative to the node's rest pose* (as authored by tools/models/generate_models.py),
 * so a frame is: [reset] -> pose calls -> [commit].
 *
 * Sign convention (model faces +Z, +Y up): a limb hanging down swings FORWARD with a NEGATIVE [pitch];
 * the top of an upright part (body, head) leans forward with a POSITIVE [pitch].
 */
class Rig(model: Model) {

    val instance = ModelInstance(model)

    private class Rest(val node: Node, val t: Vector3, val r: Quaternion, val s: Vector3)

    private val rest = HashMap<String, Rest>()
    private val tmpQ = Quaternion()
    private val tmpV = Vector3()

    init {
        fun collect(n: Node) {
            rest[n.id] = Rest(n, Vector3(n.translation), Quaternion(n.rotation), Vector3(n.scale))
            n.children.forEach { collect(it) }
        }
        instance.nodes.forEach { collect(it) }
    }

    fun has(id: String) = rest.containsKey(id)

    fun reset() {
        for (r in rest.values) {
            r.node.translation.set(r.t)
            r.node.rotation.set(r.r)
            r.node.scale.set(r.s)
        }
    }

    fun pitch(id: String, rad: Float) { rest[id]?.node?.rotation?.mul(tmpQ.setFromAxisRad(1f, 0f, 0f, rad)) }
    fun yaw(id: String, rad: Float)   { rest[id]?.node?.rotation?.mul(tmpQ.setFromAxisRad(0f, 1f, 0f, rad)) }
    fun roll(id: String, rad: Float)  { rest[id]?.node?.rotation?.mul(tmpQ.setFromAxisRad(0f, 0f, 1f, rad)) }
    fun move(id: String, x: Float, y: Float, z: Float) { rest[id]?.node?.translation?.add(x, y, z) }
    fun scale(id: String, sx: Float, sy: Float, sz: Float) {
        rest[id]?.node?.let { it.scale.set(it.scale.x * sx, it.scale.y * sy, it.scale.z * sz) }
    }
    fun scale(id: String, s: Float) = scale(id, s, s, s)

    fun commit() = instance.calculateTransforms()

    /** World-space position of a node's origin (call after [commit]); null when the model has no such node. */
    fun worldPos(id: String, out: Vector3): Vector3? {
        val n = rest[id]?.node ?: return null
        return out.set(0f, 0f, 0f).mul(tmpM.set(instance.transform).mul(n.globalTransform))
    }

    private val tmpM = com.badlogic.gdx.math.Matrix4()

    fun setTeamColor(c: Color) { material("team")?.set(ColorAttribute.createDiffuse(c)) }
    fun setGlowColor(c: Color) { material("glow")?.set(ColorAttribute.createEmissive(c)) }

    /** 1 = opaque, lower fades the whole instance. */
    fun setOpacity(a: Float) {
        for (m in instance.materials) {
            val b = m.get(BlendingAttribute.Type) as BlendingAttribute?
            if (b == null) m.set(BlendingAttribute(true, a)) else b.opacity = a
        }
    }

    private fun material(id: String): Material? = instance.materials.firstOrNull { it.id == id }
}

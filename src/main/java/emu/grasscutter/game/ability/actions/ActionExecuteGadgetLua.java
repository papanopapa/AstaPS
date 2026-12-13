package emu.grasscutter.game.ability.actions;

import com.google.protobuf.ByteString;
import emu.grasscutter.data.binout.AbilityModifier.AbilityModifierAction;
import emu.grasscutter.game.ability.Ability;
import emu.grasscutter.game.ability.PredicateEvaluator;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.GameEntity;
import java.util.List;
import java.util.Map;

@AbilityAction(AbilityModifierAction.Type.ExecuteGadgetLua)
public class ActionExecuteGadgetLua extends AbilityActionHandler {
    @Override
    public boolean execute(
            Ability ability,
            AbilityModifierAction action,
            ByteString abilityData,
            GameEntity target) {
        if (action.predicates != null && !action.predicates.isEmpty()) {
            @SuppressWarnings("unchecked")
            var predicates = (List<Map<String, Object>>) (List<?>) action.predicates;
            if (!PredicateEvaluator.all(predicates, ability, ability.getOwner(), target, action)) {
                return true;
            }
        }

        var gadget = resolveGadget(ability, target, action);
        if (gadget == null) {
            return false;
        }

        var param1 = action.param1.getInt(ability);
        var param2 = action.param2.getInt(ability);
        var param3 = action.param3.getInt(ability);

        // EntityGadget applies the parameter through its controller script, and falls back to the
        // authored gadget state when there is no controller to run. Routing both through the same
        // entry point is what keeps ability-driven gadget Lua (compass cranes, Sakura boughs,
        // sliding walls) and the client's ExecuteGadgetLuaReq in agreement.
        gadget.onClientExecuteRequest(param1, param2, param3);
        return true;
    }

    /**
     * The gadget this action drives.
     *
     * <p>The authored configs name either the action target or - far more often - leave it empty
     * and mean the ability owner. The previous code only ever looked at the owner and gave up
     * entirely when it had no controller, which silently dropped every ExecuteGadgetLua issued by
     * a gadget ability whose gadget has no server controller.
     */
    private static EntityGadget resolveGadget(
            Ability ability, GameEntity target, AbilityModifierAction action) {
        if (action.target != null && !action.target.isEmpty()) {
            var named = resolveTarget(ability, target, action.target);
            if (named instanceof EntityGadget gadget) {
                return gadget;
            }
        }

        if (target instanceof EntityGadget gadget) {
            return gadget;
        }

        return ability.getOwner() instanceof EntityGadget gadget ? gadget : null;
    }
}

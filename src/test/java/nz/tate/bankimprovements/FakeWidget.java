package nz.tate.bankimprovements;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;

/**
 * A widget for tests: a bag of properties behind the {@link Widget} interface. Setters store,
 * getters read back (or a default), and children are created and indexed like the game's.
 */
final class FakeWidget
{
	final Map<String, Object> props = new HashMap<>();
	final Map<Integer, String> actions = new HashMap<>();
	final List<Widget> children = new ArrayList<>();
	Widget parent;
	int id;
	int index = -1;
	Widget self;

	private FakeWidget()
	{
	}

	static Widget create(int id, int type, Widget parent, int index)
	{
		FakeWidget f = new FakeWidget();
		f.id = id;
		f.parent = parent;
		f.index = index;
		f.props.put("Type", type);
		f.props.put("ItemId", -1);
		f.self = (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class[]{Widget.class},
			(proxy, m, args) -> f.invoke(m, args));
		WIDGETS.put(f.self, f);
		return f.self;
	}

	private static final Map<Widget, FakeWidget> WIDGETS = new java.util.IdentityHashMap<>();

	static FakeWidget of(Widget w)
	{
		return WIDGETS.get(w);
	}

	/** Adds a child at the next index, as the game's own build or another plugin would. */
	static Widget addChild(Widget parent, int type)
	{
		FakeWidget p = of(parent);
		Widget child = create(p.id, type, parent, p.children.size());
		p.children.add(child);
		return child;
	}

	private Object invoke(Method m, Object[] args)
	{
		String name = m.getName();
		switch (name)
		{
			case "hashCode":
				return System.identityHashCode(self);
			case "equals":
				return self == args[0];
			case "toString":
				return "FakeWidget[" + index + " item " + props.get("ItemId") + " " + props + "]";
			case "getId":
				return id;
			case "getIndex":
				return index;
			case "getParent":
				return parent;
			case "getParentId":
				return parent == null ? -1 : of(parent).id;
			case "getChild":
			{
				int i = (Integer) args[0];
				return i >= 0 && i < children.size() ? children.get(i) : null;
			}
			case "getChildren":
			case "getDynamicChildren":
				return children.toArray(new Widget[0]);
			case "getStaticChildren":
			case "getNestedChildren":
				return new Widget[0];
			case "createChild":
				return addChild(self, (Integer) args[args.length == 1 ? 0 : 1]);
			case "deleteAllChildren":
				children.clear();
				return null;
			case "isSelfHidden":
				return bool("Hidden");
			case "isHidden":
				return bool("Hidden") || parent != null && parent.isHidden();
			case "getWidth":
				return integer("OriginalWidth");
			case "getHeight":
				return integer("OriginalHeight");
			case "getRelativeX":
				return integer("OriginalX");
			case "getRelativeY":
				return integer("OriginalY");
			case "getBounds":
				return new java.awt.Rectangle(integer("OriginalX"), integer("OriginalY"), integer("OriginalWidth"), integer("OriginalHeight"));
			case "setAction":
				actions.put((Integer) args[0], (String) args[1]);
				return null;
			case "getActions":
			{
				String[] out = new String[10];
				actions.forEach((k, v) -> out[k] = v);
				return out;
			}
			case "revalidate":
			case "revalidateScroll":
				return null;
			default:
				break;
		}
		if (name.startsWith("set") && args != null && args.length == 1)
		{
			props.put(name.substring(3), args[0]);
			return m.getReturnType() == Widget.class ? self : null;
		}
		String key = name.startsWith("get") ? name.substring(3) : name.startsWith("is") ? name.substring(2) : null;
		if (key != null && (args == null || args.length == 0))
		{
			Object v = props.get(key);
			if (v != null)
			{
				return v;
			}
			return defaultFor(m.getReturnType());
		}
		if (m.getReturnType() == Widget.class)
		{
			return self;
		}
		return defaultFor(m.getReturnType());
	}

	private boolean bool(String key)
	{
		return Boolean.TRUE.equals(props.get(key));
	}

	private int integer(String key)
	{
		Object v = props.get(key);
		return v == null ? 0 : (Integer) v;
	}

	private static Object defaultFor(Class<?> type)
	{
		if (type == int.class)
		{
			return 0;
		}
		if (type == boolean.class)
		{
			return false;
		}
		if (type == long.class)
		{
			return 0L;
		}
		return null;
	}

	static boolean isGraphic(Widget w)
	{
		return w.getType() == WidgetType.GRAPHIC;
	}
}

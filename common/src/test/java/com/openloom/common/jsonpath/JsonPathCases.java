package com.openloom.common.jsonpath;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSONPath 兼容性用例矩阵：snack4（golden 生成侧）与自建引擎（验证侧）共用同一批文档与路径。
 */
public final class JsonPathCases {

    private JsonPathCases() {
    }

    /**
     * 单条用例。
     *
     * @param doc  文档键名
     * @param path JSONPath 表达式
     */
    public record Case(String doc, String path) {
        @Override
        public String toString() {
            return doc + " :: " + path;
        }
    }

    public static final Map<String, String> DOCS = new LinkedHashMap<>();
    public static final List<Case> CASES = new ArrayList<>();

    private static final String STORE = """
            {"store":{"book":[
              {"category":"reference","author":"Nigel Rees","title":"Sayings of the Century","price":8.95},
              {"category":"fiction","author":"Evelyn Waugh","title":"Sword of Honour","price":12.99},
              {"category":"fiction","author":"Herman Melville","title":"Moby Dick","isbn":"0-553-21311-3","price":8.99},
              {"category":"fiction","author":"J. R. R. Tolkien","title":"The Lord of the Rings","isbn":"0-395-19395-8","price":22.99}],
             "bicycle":{"color":"red","price":399}},
             "expensive":10}
            """;

    private static final String NUMS = """
            {"nums":[1,2,3,4,5],"big":[10,20,30],"strs":["a","bb","ccc"],
             "flags":[true,false,true],"mixed":[1,"a",true,null,{"k":1},[2,3]],
             "nil":null,"emptyArr":[],"emptyObj":{},
             "nested":{"a":{"b":[{"v":1},{"v":2},{"v":3}]}},
             "name":"root","age":18,"score":90.5}
            """;

    private static final String USERS = """
            {"users":[
              {"name":"Amy","age":20,"tags":["x"],"addr":{"city":"SZ"},"active":true},
              {"name":"Bob","age":30,"tags":["y","z"],"addr":{"city":"GZ"},"active":false},
              {"name":"Cid","age":40,"tags":[],"addr":{"city":"SH"},"active":true}],
             "meta":{"total":3,"page":1},"nums":[5,10,15]}
            """;

    private static final String DEEP = """
            {"a":{"b":{"c":{"d":[10,20,30]}}},"x":[{"a":1},{"a":2}]}
            """;

    private static final String API = """
            {"addr":[{"ip":"192.168.1.1","port":80},{"ip":"192.168.1.2","port":81}],
             "name":"demo","port":8080,"enabled":true}
            """;

    private static final String TOP_ARRAY = """
            [1,"a",true,null,{"k":1},[2,3]]
            """;

    private static final String EMPTY_OBJ = "{}";
    private static final String EMPTY_ARR = "[]";

    private static final String[] GENERIC = {
            "$", "$.*", "$[*]", "$..*", "$..name", "$[0]", "$[-1]", "$[0:2]", "$[:2]", "$[2:]", "$[::-1]",
            "$.length()", "$.count()", "$.keys()", "$.first()", "$.last()", "$.index(0)", "$.value()",
            "$.min()", "$.max()", "$.sum()", "$.avg()", "$.stddev()",
            "$.match('/a/')", "$.search('/a/')", "$.concat('x')", "$['name']", "$.name"
    };

    static {
        DOCS.put("store", STORE);
        DOCS.put("nums", NUMS);
        DOCS.put("users", USERS);
        DOCS.put("deep", DEEP);
        DOCS.put("api", API);
        DOCS.put("topArray", TOP_ARRAY);
        DOCS.put("emptyObj", EMPTY_OBJ);
        DOCS.put("emptyArr", EMPTY_ARR);

        // A. 通用路径：覆盖名称/索引/切片/通配/后代/过滤器缺席/函数/非法字符，逐文档跑边界
        for (String doc : DOCS.keySet()) {
            add(doc, GENERIC);
        }

        // B. store 专项：RFC 9535 经典路径 + 过滤器运算符
        add("store",
                "$.store.book[0].title",
                "$.store.book[0,1]",
                "$.store.book[*].author",
                "$.store.book[*]['author','price']",
                "$..author",
                "$.store.*",
                "$.store..price",
                "$..book[2]",
                "$..book[2].title",
                "$..book[-1]",
                "$..book[0,1]",
                "$..book[:2]",
                "$..book[?(@.isbn)]",
                "$..book[?(@.price<10)]",
                "$..book[?(@.price>10 && @.price<20)]",
                "$..book[?(@.category=='fiction')]",
                "$..book[?(@.category in ['fiction','reference'])]",
                "$..book[?(!@.isbn)]",
                "$..book[?(@.title =~ /.*of.*/)]",
                "$..book[?(@.title contains 'of')]",
                "$..book[?(@.title startsWith 'S')]",
                "$..book[?(@.title endsWith 's')]",
                "$..book[?(@.price >= 12.99)]",
                "$..book[?(@.price != 8.95)]",
                "$.store.book.length()",
                "$.store.book.count()",
                "$.store.book.sum(@.price)",
                "$.store.bicycle.price",
                "$.store.bicycle.color",
                "$..price",
                "$.expensive",
                "$['store']['bicycle']['color']"
        );

        // C. nums 专项：切片 / 负数索引 / 算术 / 聚合 / 单值与列表模式
        add("nums",
                "$.nums[1:3]",
                "$.nums[::2]",
                "$.nums[1:]",
                "$.nums[:3]",
                "$.nums[-3:]",
                "$.nums[-1]",
                "$.nums[10]",
                "$.nums[-10]",
                "$.nums[3:1]",
                "$.nums[1:1]",
                "$.nums[0:2:1]",
                "$.nums[?(@ > 3)]",
                "$.nums[?(@ >= 3)]",
                "$.nums[?(@ <= 2)]",
                "$.nums[?(@ == 3)]",
                "$.nums[?(@ != 3)]",
                "$.nums[?(@ % 2 == 0)]",
                "$.nums[?(@ + 1 > 3)]",
                "$.nums[?(@ - 1 < 2)]",
                "$.nums[?(@ * 2 == 6)]",
                "$.nums[?(@ / 2 == 2.5)]",
                "$.nums[(@.length-1)]",
                "$.nums.length()",
                "$.nums.count()",
                "$.nums.sum()",
                "$.nums.avg()",
                "$.nums.min()",
                "$.nums.max()",
                "$.nums.stddev()",
                "$.nums.first()",
                "$.nums.last()",
                "$.nums.index(2)",
                "$.nums.value()",
                "$.nums[?(@ anyof [2,4])]",
                "$.nums[?(@ noneof [2,4])]"
        );

        // D. users 专项：对象属性过滤 / 逻辑组合 / 多词运算符 / 嵌套路径比较
        add("users",
                "$.users[?(@.tags size 1)]",
                "$.users[?(@.tags empty false)]",
                "$.users[?(@.tags empty true)]",
                "$.users[?(@.name anyof ['Amy','Cid'])]",
                "$.users[?(@.name noneof ['Amy'])]",
                "$.users[?(@.tags subsetof ['x','y','z'])]",
                "$.users[?(@.active)]",
                "$.users[?(@.active == true)]",
                "$.users[?(@.addr.city == 'SZ')]",
                "$.users[?(@.age > 20 && @.age < 40)]",
                "$.users[?(@.age < 20 || @.age > 35)]",
                "$.users[?(!(@.active))]",
                "$.users[?(@.name != 'Bob')]",
                "$.users[?(@.name in ['Amy','Bob'])]",
                "$.users[?(@.name nin ['Bob'])]",
                "$.users[?(@.name =~ /^A/)]",
                "$.users[?(@.name =~ /a/i)]",
                "$.users[?(@.name contains 'y')]",
                "$.users[?(@.missing)]",
                "$.users[?(1 == 1)]",
                "$.users[?(true)]",
                "$.users[?(@.age > @.name)]",
                "$.users[*].name",
                "$.users[*].addr.city",
                "$.users..city",
                "$.users.length()",
                "$.users.keys()",
                "$.meta.total",
                "$.users[0].tags[0]"
        );

        // E. deep 专项：后代与多级通配
        add("deep",
                "$.a.b.c.d",
                "$.a.b.c.d[1]",
                "$..d",
                "$..d[*]",
                "$..c.d[0]",
                "$.x[*].a",
                "$..a",
                "$..*",
                "$..[0]",
                "$..[?(@ > 15)]"
        );

        // F. api 专项：seed 中实际使用的 length() 表达式
        add("api",
                "$.addr.length()",
                "$.addr[0].ip",
                "$.addr[*].ip",
                "$.addr[?(@.port > 80)].ip",
                "$.port",
                "$.enabled",
                "$..ip"
        );

        // G. 非法路径：必须抛异常（不静默返回）
        add("nums", "nums[0]", "$.a[", "$.users[?(@.age > )]", "$.users[?(@.age @ 1)]", "$.nums[1:2:3:4]");
    }

    private static void add(String doc, String... paths) {
        for (String p : paths) {
            CASES.add(new Case(doc, p));
        }
    }
}
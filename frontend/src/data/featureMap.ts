export type ThirdLevelPage = {
  title: string;
  intro: string;
  items: string[];
};

export type SecondLevelNav = {
  title: string;
  pages: ThirdLevelPage[];
};

export type ModuleConfig = {
  id: string;
  title: string;
  subtitle: string;
  color: string;
  route: string;
  stats: { label: string; value: string }[];
  secondNavs: SecondLevelNav[];
};

export const moduleConfigs: ModuleConfig[] = [
  {
    id: 'cash-panorama',
    title: '现金流分析',
    subtitle: '短信解析、银行账户、组织层级与合同款项联动的现金全景。',
    color: '#165dff',
    route: '/cash-panorama',
    stats: [
      { label: '已上线页面', value: '3' },
      { label: '数据来源', value: '短信/合同' },
      { label: '演示状态', value: '本地闭环' }
    ],
    secondNavs: [
      {
        title: '现金流全景分析',
        pages: [
          {
            title: '现金变化趋势分析',
            intro: '按时间周期、银行、账户和收支方向分析现金流。',
            items: ['日/周/月/季/年维度切换', '流入、流出和净现金流趋势', '银行账户收支变化', '收支明细与合同关联状态']
          },
          {
            title: '现金流全景图',
            intro: '按集团、公司、分部、银行和账户层级展示资金分布。',
            items: ['组织与账户分层展示', '流入、流出和余额汇总', '盈余与亏损账户标识', '异动账户高亮和下钻']
          }
        ]
      },
      {
        title: '短信管理',
        pages: [
          {
            title: '短信数据处理',
            intro: '短信模板解析、同步游标、运行历史和结构化记录查询。',
            items: ['短信模板管理与解析测试', '短信事件查询', '本地模拟增量同步', '账户、金额和交易日期结构化']
          }
        ]
      }
    ]
  },
  {
    id: 'fact-knowledge',
    title: '合同数据',
    subtitle: '合同上传、解析、人工修正、款项重建和导入确认。',
    color: '#0fc6c2',
    route: '/fact-knowledge',
    stats: [
      { label: '已上线页面', value: '1' },
      { label: '解析方式', value: '文本/OCR/VLM' },
      { label: '数据状态', value: '演示库' }
    ],
    secondNavs: [
      {
        title: '合同全生命周期',
        pages: [
          {
            title: '合同数据管理',
            intro: '统一管理合同原文、解析结果、收付款款项、分类和软删除。',
            items: ['合同上传与导入确认', '合同文本和OCR解析', '合同字段与款项编辑', '合同分类、同步和软删除']
          }
        ]
      }
    ]
  },
  {
    id: 'monitoring-trace',
    title: '监测与匹配',
    subtitle: '合同付款节点、金额异常和短信候选匹配的人工确认闭环。',
    color: '#ff7d00',
    route: '/monitoring-trace',
    stats: [
      { label: '已上线页面', value: '1' },
      { label: '监测对象', value: '合同款项' },
      { label: '匹配方式', value: '规则+人工确认' }
    ],
    secondNavs: [
      {
        title: '合同关联监测',
        pages: [
          {
            title: '合同关联监测',
            intro: '展示付款提醒、金额不匹配预警、候选短信和人工匹配操作。',
            items: ['付款节点提醒', '金额无法匹配预警', '短信候选匹配', '人工确认关联']
          }
        ]
      }
    ]
  },
  {
    id: 'arap-optimize',
    title: '收付与资金优化',
    subtitle: '应收应付账龄、付款优先级、资金计划、调度和闲置资金分析。',
    color: '#722ed1',
    route: '/arap-optimize',
    stats: [
      { label: '已上线页面', value: '7' },
      { label: '管理域', value: '应收/应付/资金' },
      { label: '数据来源', value: '合同款项' }
    ],
    secondNavs: [
      {
        title: '应收款管理',
        pages: [
          {
            title: '应收动态管理',
            intro: '按合同、客户和到期日查看应收款、逾期和回款状态。',
            items: ['应收合同分类', '到期日和账龄筛选', '客户与合同汇总', '回款状态跟踪']
          },
          {
            title: '应收未收预警',
            intro: '集中展示逾期、临近到期和需要催收的应收款项。',
            items: ['逾期金额统计', '到期预警清单', '客户催收视图', '回款状态处理']
          }
        ]
      },
      {
        title: '应付款管理',
        pages: [
          {
            title: '应付款动态管理',
            intro: '按合同、供应商和到期日管理应付款明细与付款状态。',
            items: ['应付合同分类', '付款时间和账期计算', '供应商维度汇总', '付款状态跟踪']
          },
          {
            title: '应付款优先级规则配置',
            intro: '维护付款优先级规则并查看资金约束下的建议顺序。',
            items: ['优先级规则配置', '逾期和账期权重', '战略供应商标记', '付款顺序建议']
          },
          {
            title: '应付计划管理',
            intro: '基于付款节点生成付款计划并匹配可用资金。',
            items: ['付款计划预测', '资金缺口匹配', '计划批次管理', '到期付款提醒']
          }
        ]
      },
      {
        title: '现金流优化调度',
        pages: [
          {
            title: '资金调度决策支持',
            intro: '预测资金缺口并展示主体间余缺调剂建议。',
            items: ['未来现金流预测', '缺口成因分析', '内部调拨建议', '付款压力模拟']
          },
          {
            title: '闲置资金管理',
            intro: '识别闲置资金规模并展示资金归集和稳健增值建议。',
            items: ['闲置资金识别', '主体资金分布', '资金归集方案', '存款或理财建议']
          }
        ]
      }
    ]
  },
  {
    id: 'strategy-risk',
    title: '投资风险评估',
    subtitle: '投资规模、回收期、现金流压力和风险预警的量化评估。',
    color: '#f53f3f',
    route: '/strategy-risk',
    stats: [
      { label: '已上线页面', value: '2' },
      { label: '评估周期', value: '12周' },
      { label: '数据来源', value: '合同与余额' }
    ],
    secondNavs: [
      {
        title: '投资活动风险',
        pages: [
          {
            title: '投资项目现金流评估',
            intro: '评估投资规模匹配度、回收周期和未来现金流压力。',
            items: ['投资规模与可用资金匹配', '回收期分析', '12周现金流压力预测', '投资项目清单']
          },
          {
            title: '投资风险预警',
            intro: '展示资金占用、回收偏差和现金流压力预警。',
            items: ['资金占用过高提示', '回收进度偏差', '压力周和缺口统计', '风险处置建议']
          }
        ]
      }
    ]
  }
];

export const totalFeatureCount = moduleConfigs.reduce(
  (sum, module) => sum + module.secondNavs.reduce((inner, second) => inner + second.pages.length, 0),
  0
);

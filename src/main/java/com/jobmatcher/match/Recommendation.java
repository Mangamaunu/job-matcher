package com.jobmatcher.match;

/** Whether the candidate should apply to the vacancy. */
public enum Recommendation {

	APPLY,

	/** Apply, but clarify the red flags first or during the interview. */
	APPLY_WITH_CAVEATS,

	SKIP
}
